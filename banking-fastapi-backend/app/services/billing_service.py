from __future__ import annotations

import secrets
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any

from app.core.config import Settings
from app.core.redaction import redact_payload
from app.providers.base import CheckoutSessionResult, PaymentProvider, ProviderValidationError
from app.services.invoice_pdf import generate_invoice_pdf
from app.storage.billing_repository import (
    BillingRepository,
    InvoiceRecord,
    PaymentMethodRecord,
    SubscriptionRecord,
)
from app.storage.repository import BankingRepository


@dataclass(frozen=True)
class DailyBillingSummary:
    due_checked: int
    renewed: int
    requires_action: int
    retried_past_due: int
    downgraded: int
    canceled: int
    errors: int


class BillingEngineService:
    """Own recurring-billing engine with CIT tokenization, MIT renewals, 1/3/5 retries, 7d grace downgrade, and 3DS."""

    RETRY_SCHEDULE_DAYS = (1, 3, 5)
    GRACE_PERIOD_DAYS = 7

    def __init__(
        self,
        *,
        provider: PaymentProvider,
        banking_repository: BankingRepository,
        billing_repository: BillingRepository,
        settings: Settings,
        app_base_url: str = "https://app.sandbox.example.com",
    ) -> None:
        self.provider = provider
        self.banking_repository = banking_repository
        self.billing_repository = billing_repository
        self.settings = settings
        self.app_base_url = app_base_url.rstrip("/")

    def _billing_period_days(self, interval: str) -> int:
        return 365 if interval == "annual" else 30

    def _resolve_email(self, user_id: str) -> str:
        return f"{user_id}@customer.globalmarket.local"

    def run_daily_billing(self, *, now: datetime | None = None) -> DailyBillingSummary:
        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        due = self.billing_repository.list_due_subscriptions(current)

        renewed = 0
        requires_action = 0
        retried_past_due = 0
        downgraded = 0
        canceled = 0
        errors = 0

        for sub in due:
            try:
                if sub.cancel_at_period_end and sub.current_period_end <= current:
                    self.billing_repository.update_subscription(
                        sub.id,
                        status="canceled",
                        next_retry_at=None,
                        grace_until=None,
                    )
                    self.billing_repository.record_notification(
                        user_id=sub.user_id,
                        subscription_id=sub.id,
                        notification_type="subscription_canceled",
                        recipient_email=self._resolve_email(sub.user_id),
                        subject="Subscription Canceled",
                        body="Your subscription has been canceled at the end of your billing period.",
                        created_at=current,
                    )
                    canceled += 1
                    continue

                if sub.status == "past_due" and sub.grace_until is not None and current >= sub.grace_until:
                    self._downgrade_subscription(sub, now=current, reason="Grace period expired after retries")
                    downgraded += 1
                    continue

                plan = self.billing_repository.get_plan_by_id(sub.plan_id)
                if plan is None or plan.interval == "free":
                    continue

                price = self.billing_repository.get_plan_price(plan.id, sub.currency)
                if price is None:
                    raise ProviderValidationError(f"Missing plan price for {plan.code} in {sub.currency}")

                pm = self._select_payment_method(sub)
                if pm is None:
                    self._handle_failed_renewal(sub, invoice=None, now=current, reason="No stored payment method")
                    if self.billing_repository.get_subscription(sub.id).status == "downgraded":  # type: ignore[union-attr]
                        downgraded += 1
                    else:
                        retried_past_due += 1
                    continue

                if pm.method == "ideal" and not self.settings.globalpayments.ideal_recurring_enabled:
                    self._handle_failed_renewal(
                        sub,
                        invoice=None,
                        now=current,
                        reason="iDEAL recurring mandate feature flag disabled (GP_IDEAL_RECURRING=false)",
                    )
                    if self.billing_repository.get_subscription(sub.id).status == "downgraded":  # type: ignore[union-attr]
                        downgraded += 1
                    else:
                        retried_past_due += 1
                    continue

                invoice = self._get_or_create_renewal_invoice(sub, subtotal_minor=price.amount_minor, vat_bps=price.vat_bps, now=current)
                order_id = invoice.payment_order_id or f"SUB-{current.strftime('%Y%m%d')}-{uuid.uuid4().hex[:8].upper()}"
                idem_key = f"sub:{sub.id}:inv:{invoice.id}:attempt:{sub.retry_count + 1}"

                charge_res = self.provider.charge_stored_method(
                    order_id=order_id,
                    payment_method_token=pm.token,
                    customer_ref=pm.payer_ref or f"payer_{sub.user_id}",
                    amount_minor=invoice.total_minor,
                    currency=invoice.currency,
                    idempotency_key=idem_key,
                    method=pm.method,
                    initiator="merchant",
                    stored_credential_reason="recurring",
                )

                if charge_res.status == "succeeded":
                    self.billing_repository.update_invoice(
                        invoice.id,
                        status="paid",
                        payment_order_id=order_id,
                        gateway_transaction_id=charge_res.gateway_transaction_id,
                        paid_at=current,
                    )
                    days = self._billing_period_days(plan.interval)
                    self.billing_repository.update_subscription(
                        sub.id,
                        status="active",
                        current_period_start=current,
                        current_period_end=current + timedelta(days=days),
                        grace_until=None,
                        retry_count=0,
                        first_failed_at=None,
                        next_retry_at=None,
                        last_invoice_id=invoice.id,
                    )
                    self.banking_repository.write_audit_log(
                        actor_id="system:billing_scheduler",
                        action="subscription.renewed",
                        entity_type="subscription",
                        entity_id=sub.id,
                        details_redacted={
                            "invoice_id": invoice.id,
                            "total_minor": invoice.total_minor,
                            "currency": invoice.currency,
                        },
                    )
                    self.billing_repository.record_notification(
                        user_id=sub.user_id,
                        subscription_id=sub.id,
                        notification_type="renewal_succeeded",
                        recipient_email=self._resolve_email(sub.user_id),
                        subject=f"Invoice {invoice.invoice_number} Paid",
                        body=f"Your {plan.name} subscription has renewed.",
                        created_at=current,
                    )
                    renewed += 1

                elif charge_res.status == "requires_action":
                    auth_token = secrets.token_urlsafe(24)
                    auth_url = f"{self.app_base_url}/billing/authenticate/{auth_token}"
                    self.billing_repository.update_invoice(
                        invoice.id,
                        status="requires_action",
                        payment_order_id=order_id,
                        gateway_transaction_id=charge_res.gateway_transaction_id,
                        auth_challenge_token=auth_token,
                        auth_challenge_url=auth_url,
                    )
                    self.billing_repository.update_subscription(
                        sub.id,
                        status="requires_action",
                        last_invoice_id=invoice.id,
                        next_retry_at=None,
                    )
                    self.billing_repository.record_notification(
                        user_id=sub.user_id,
                        subscription_id=sub.id,
                        notification_type="sca_authentication_required",
                        recipient_email=self._resolve_email(sub.user_id),
                        subject="Action Required: Authenticate your subscription payment",
                        body="Strong Customer Authentication (3D Secure) is required to complete your renewal.",
                        action_url=auth_url,
                        created_at=current,
                    )
                    self.banking_repository.write_audit_log(
                        actor_id="system:billing_scheduler",
                        action="subscription.requires_action",
                        entity_type="subscription",
                        entity_id=sub.id,
                        details_redacted={"invoice_id": invoice.id, "order_id": order_id},
                    )
                    requires_action += 1

                else:
                    self._handle_failed_renewal(
                        sub,
                        invoice=invoice,
                        now=current,
                        reason=charge_res.failure_message or "Card charge declined",
                        order_id=order_id,
                    )
                    updated_sub = self.billing_repository.get_subscription(sub.id)
                    if updated_sub and updated_sub.status == "downgraded":
                        downgraded += 1
                    else:
                        retried_past_due += 1

            except Exception as exc:
                errors += 1
                self.banking_repository.write_audit_log(
                    actor_id="system:billing_scheduler",
                    action="subscription.billing_error",
                    entity_type="subscription",
                    entity_id=sub.id,
                    details_redacted={"error": str(exc)},
                )

        return DailyBillingSummary(
            due_checked=len(due),
            renewed=renewed,
            requires_action=requires_action,
            retried_past_due=retried_past_due,
            downgraded=downgraded,
            canceled=canceled,
            errors=errors,
        )

    def _select_payment_method(self, sub: SubscriptionRecord) -> PaymentMethodRecord | None:
        if sub.payment_method_id:
            pm = self.billing_repository.get_payment_method(sub.payment_method_id)
            if pm and pm.status == "active":
                return pm
        methods = self.billing_repository.list_payment_methods(sub.user_id)
        return methods[0] if methods else None

    def _get_or_create_renewal_invoice(
        self,
        sub: SubscriptionRecord,
        *,
        subtotal_minor: int,
        vat_bps: int,
        now: datetime,
    ) -> InvoiceRecord:
        if sub.last_invoice_id:
            prev = self.billing_repository.get_invoice(sub.last_invoice_id)
            if prev and prev.status in {"open", "past_due", "requires_action"}:
                return prev
        return self.billing_repository.create_invoice(
            subscription_id=sub.id,
            user_id=sub.user_id,
            currency=sub.currency,
            subtotal_minor=subtotal_minor,
            vat_bps=vat_bps,
            issued_at=now,
        )

    def _handle_failed_renewal(
        self,
        sub: SubscriptionRecord,
        *,
        invoice: InvoiceRecord | None,
        now: datetime,
        reason: str,
        order_id: str | None = None,
    ) -> None:
        if invoice is not None:
            self.billing_repository.update_invoice(
                invoice.id,
                status="past_due",
                payment_order_id=order_id,
            )

        first_fail = sub.first_failed_at or now
        grace_until = sub.grace_until or (first_fail + timedelta(days=self.GRACE_PERIOD_DAYS))
        next_count = sub.retry_count + 1

        if now >= grace_until or next_count > len(self.RETRY_SCHEDULE_DAYS):
            if sub.retry_count >= len(self.RETRY_SCHEDULE_DAYS) and now < grace_until:
                # Final scheduled retry failed; wait until 7-day grace window elapses to downgrade
                self.billing_repository.update_subscription(
                    sub.id,
                    status="past_due",
                    grace_until=grace_until,
                    first_failed_at=first_fail,
                    retry_count=next_count,
                    next_retry_at=grace_until,
                    last_invoice_id=invoice.id if invoice else sub.last_invoice_id,
                )
                return
            self._downgrade_subscription(sub, now=now, reason=reason)
            return

        offset_days = self.RETRY_SCHEDULE_DAYS[next_count - 1]
        next_retry = first_fail + timedelta(days=offset_days)
        if next_retry <= now:
            next_retry = now + timedelta(days=1)

        self.billing_repository.update_subscription(
            sub.id,
            status="past_due",
            grace_until=grace_until,
            first_failed_at=first_fail,
            retry_count=next_count,
            next_retry_at=next_retry,
            last_invoice_id=invoice.id if invoice else sub.last_invoice_id,
        )
        self.billing_repository.record_notification(
            user_id=sub.user_id,
            subscription_id=sub.id,
            notification_type="renewal_failed_retry_scheduled",
            recipient_email=self._resolve_email(sub.user_id),
            subject=f"Payment Failed (Attempt {next_count}) - Retry Scheduled",
            body=f"Renewal payment failed ({reason}). Next automatic retry: {next_retry.strftime('%Y-%m-%d')}.",
            created_at=now,
        )

    def _downgrade_subscription(self, sub: SubscriptionRecord, *, now: datetime, reason: str) -> None:
        free_plan = self.billing_repository.get_plan_by_code("free")
        target_plan_id = free_plan.id if free_plan else sub.plan_id
        self.billing_repository.update_subscription(
            sub.id,
            plan_id=target_plan_id,
            status="downgraded",
            next_retry_at=None,
        )
        self.billing_repository.record_notification(
            user_id=sub.user_id,
            subscription_id=sub.id,
            notification_type="subscription_downgraded",
            recipient_email=self._resolve_email(sub.user_id),
            subject="Subscription Downgraded After Grace Period",
            body=f"Your subscription was downgraded to the Free tier ({reason}).",
            created_at=now,
        )
        self.banking_repository.write_audit_log(
            actor_id="system:billing_scheduler",
            action="subscription.downgraded",
            entity_type="subscription",
            entity_id=sub.id,
            details_redacted={"reason": reason},
        )

    def get_billing_summary(self, user_id: str) -> dict[str, Any]:
        sub = self.billing_repository.get_subscription_for_user(user_id)
        methods = self.billing_repository.list_payment_methods(user_id)
        invoices = self.billing_repository.list_invoices(user_id)
        plan = self.billing_repository.get_plan_by_id(sub.plan_id) if sub else None

        return {
            "subscription": (
                {
                    "id": sub.id,
                    "plan_code": plan.code if plan else sub.plan_id,
                    "plan_name": plan.name if plan else "Plan",
                    "currency": sub.currency,
                    "status": sub.status,
                    "current_period_end": sub.current_period_end.isoformat(),
                    "cancel_at_period_end": sub.cancel_at_period_end,
                    "grace_until": sub.grace_until.isoformat() if sub.grace_until else None,
                    "retry_count": sub.retry_count,
                }
                if sub
                else None
            ),
            "payment_methods": [
                {
                    "id": pm.id,
                    "provider": pm.provider,
                    "method": pm.method,
                    "brand": pm.brand,
                    "last4": pm.last4,
                    "exp_mmyy": pm.exp_mmyy,
                    "is_default": pm.is_default,
                }
                for pm in methods
            ],
            "invoices": [
                {
                    "id": inv.id,
                    "invoice_number": inv.invoice_number,
                    "currency": inv.currency,
                    "subtotal_minor": inv.subtotal_minor,
                    "vat_bps": inv.vat_bps,
                    "vat_minor": inv.vat_minor,
                    "total_minor": inv.total_minor,
                    "status": inv.status,
                    "issued_at": inv.issued_at.isoformat(),
                    "auth_challenge_url": inv.auth_challenge_url,
                }
                for inv in invoices
            ],
        }

    def cancel_subscription(
        self,
        *,
        user_id: str,
        subscription_id: str | None = None,
        immediate: bool = False,
    ) -> SubscriptionRecord:
        sub = (
            self.billing_repository.get_subscription(subscription_id)
            if subscription_id
            else self.billing_repository.get_subscription_for_user(user_id)
        )
        if sub is None or sub.user_id != user_id:
            raise ProviderValidationError("Subscription not found for user")
        if immediate:
            updated = self.billing_repository.update_subscription(
                sub.id,
                status="canceled",
                cancel_at_period_end=True,
                next_retry_at=None,
            )
        else:
            updated = self.billing_repository.update_subscription(
                sub.id,
                cancel_at_period_end=True,
            )
        self.banking_repository.write_audit_log(
            actor_id=user_id,
            action="subscription.cancel_requested",
            entity_type="subscription",
            entity_id=sub.id,
            details_redacted={"immediate": immediate},
        )
        return updated

    def start_retokenize_checkout(
        self,
        *,
        user_id: str,
        currency: str,
        method: str = "card",
        consent_given: bool = False,
    ) -> CheckoutSessionResult:
        if not consent_given:
            raise ProviderValidationError("Explicit consent_given=true is required for card storage")
        norm_method = method.strip().lower()
        if norm_method == "ideal" and not self.settings.globalpayments.ideal_recurring_enabled:
            raise ProviderValidationError(
                "iDEAL recurring mandate storage is disabled (GP_IDEAL_RECURRING=false); use 'card'"
            )
        norm_currency = currency.strip().upper()
        acct = self.banking_repository.get_account_for_user(user_id, norm_currency)
        if acct is None:
            raise ProviderValidationError(f"No {norm_currency} account found for user")

        order_id = f"PM-{datetime.now(timezone.utc).strftime('%Y%m%d%H%M%S')}-{uuid.uuid4().hex[:8].upper()}"
        rule = self.settings.globalpayments.currency_rules.get(norm_currency)
        verification_amount = rule.min_amount_minor if rule else 100

        session = self.provider.create_topup_checkout(
            order_id=order_id,
            amount_minor=verification_amount,
            currency=norm_currency,
            method=norm_method,
            save_payment_method=True,
            customer_ref=f"payer_{user_id}",
            metadata={"purpose": "payment_method_retokenize"},
        )
        self.banking_repository.create_pending_payment(
            account_id=acct.id,
            user_id=user_id,
            provider=self.provider.name,
            order_id=order_id,
            amount_minor=verification_amount,
            currency=norm_currency,
            method=norm_method,
            idempotency_key=f"retokenize:{order_id}",
            integration_style=session.integration_style,
        )
        self.banking_repository.write_audit_log(
            actor_id=user_id,
            action="payment_method.retokenize_started",
            entity_type="payment",
            entity_id=order_id,
            details_redacted=redact_payload({"currency": norm_currency, "method": norm_method, **session.form_fields}),
        )
        return session

    def start_3ds_authentication(self, *, user_id: str, auth_token: str) -> CheckoutSessionResult:
        invoice = self.billing_repository.get_invoice_by_auth_token(auth_token)
        if invoice is None or invoice.user_id != user_id:
            raise ProviderValidationError("Invalid or expired 3DS authentication token")
        if invoice.status == "paid":
            raise ProviderValidationError("Invoice is already paid")

        acct = self.banking_repository.get_account_for_user(user_id, invoice.currency)
        if acct is None:
            raise ProviderValidationError(f"No {invoice.currency} account found for user")

        cit_order_id = f"SCA-{datetime.now(timezone.utc).strftime('%Y%m%d%H%M%S')}-{uuid.uuid4().hex[:8].upper()}"
        session = self.provider.create_topup_checkout(
            order_id=cit_order_id,
            amount_minor=invoice.total_minor,
            currency=invoice.currency,
            method="card",
            save_payment_method=True,
            customer_ref=f"payer_{user_id}",
            metadata={"purpose": "sca_3ds_invoice_auth", "invoice_id": invoice.id},
        )
        self.banking_repository.create_pending_payment(
            account_id=acct.id,
            user_id=user_id,
            provider=self.provider.name,
            order_id=cit_order_id,
            amount_minor=invoice.total_minor,
            currency=invoice.currency,
            method="card",
            idempotency_key=f"sca3ds:{invoice.id}:{cit_order_id}",
            integration_style=session.integration_style,
        )
        self.billing_repository.update_invoice(
            invoice.id,
            status="requires_action",
            payment_order_id=cit_order_id,
        )
        return session

    def list_plans(self) -> list[dict[str, Any]]:
        plans = self.billing_repository.list_active_plans()
        catalog: list[dict[str, Any]] = []
        for plan in plans:
            prices = self.billing_repository.list_plan_prices(plan.id)
            catalog.append(
                {
                    "id": plan.id,
                    "code": plan.code,
                    "name": plan.name,
                    "interval": plan.interval,
                    "prices": [
                        {
                            "currency": pr.currency,
                            "amount_minor": pr.amount_minor,
                            "vat_bps": pr.vat_bps,
                        }
                        for pr in prices
                    ],
                }
            )
        return catalog

    def start_subscription_checkout(
        self,
        *,
        user_id: str,
        plan_code: str,
        currency: str,
        method: str = "card",
        consent_given: bool = False,
        now: datetime | None = None,
    ) -> dict[str, Any]:
        if not consent_given:
            raise ProviderValidationError("Explicit consent_given=true is required for recurring card storage")
        norm_method = method.strip().lower()
        if norm_method == "ideal" and not self.settings.globalpayments.ideal_recurring_enabled:
            raise ProviderValidationError(
                "iDEAL recurring mandates are disabled (GP_IDEAL_RECURRING=false); use 'card'"
            )

        plan = self.billing_repository.get_plan_by_code(plan_code.strip().lower())
        if plan is None or not plan.active:
            raise ProviderValidationError(f"Unknown or inactive plan: {plan_code}")
        if plan.interval == "free":
            raise ProviderValidationError("Free tier does not require checkout")

        norm_currency = currency.strip().upper()
        price = self.billing_repository.get_plan_price(plan.id, norm_currency)
        if price is None or price.amount_minor <= 0:
            raise ProviderValidationError(f"Plan '{plan.code}' has no paid price configured for {norm_currency}")

        acct = self.banking_repository.get_account_for_user(user_id, norm_currency)
        if acct is None:
            raise ProviderValidationError(f"No {norm_currency} account found for user")

        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        days = self._billing_period_days(plan.interval)

        existing_sub = self.billing_repository.get_subscription_for_user(user_id)
        if existing_sub is not None and existing_sub.status in {"active", "past_due", "requires_action"}:
            sub = self.billing_repository.update_subscription(
                existing_sub.id,
                plan_id=plan.id,
                currency=norm_currency,
                status="requires_action",
                cancel_at_period_end=False,
            )
        else:
            sub = self.billing_repository.create_subscription(
                user_id=user_id,
                plan_id=plan.id,
                payment_method_id=None,
                currency=norm_currency,
                current_period_start=current,
                current_period_end=current + timedelta(days=days),
                status="requires_action",
            )

        invoice = self.billing_repository.create_invoice(
            subscription_id=sub.id,
            user_id=user_id,
            currency=norm_currency,
            subtotal_minor=price.amount_minor,
            vat_bps=price.vat_bps,
            issued_at=current,
        )

        order_id = f"SUBCIT-{current.strftime('%Y%m%d%H%M%S')}-{uuid.uuid4().hex[:8].upper()}"
        session = self.provider.create_topup_checkout(
            order_id=order_id,
            amount_minor=invoice.total_minor,
            currency=norm_currency,
            method=norm_method,
            save_payment_method=True,
            customer_ref=f"payer_{user_id}",
            metadata={"purpose": "subscription_initial_checkout", "subscription_id": sub.id, "invoice_id": invoice.id},
        )
        self.banking_repository.create_pending_payment(
            account_id=acct.id,
            user_id=user_id,
            provider=self.provider.name,
            order_id=order_id,
            amount_minor=invoice.total_minor,
            currency=norm_currency,
            method=norm_method,
            idempotency_key=f"subcit:{invoice.id}:{order_id}",
            integration_style=session.integration_style,
        )
        self.billing_repository.update_invoice(invoice.id, status="open", payment_order_id=order_id)
        self.billing_repository.update_subscription(sub.id, last_invoice_id=invoice.id)
        self.banking_repository.write_audit_log(
            actor_id=user_id,
            action="subscription.checkout_started",
            entity_type="subscription",
            entity_id=sub.id,
            details_redacted={
                "plan_code": plan.code,
                "currency": norm_currency,
                "invoice_id": invoice.id,
                "order_id": order_id,
            },
        )
        return {
            "subscription_id": sub.id,
            "invoice_id": invoice.id,
            "order_id": session.order_id,
            "url": session.url,
            "form_fields": session.form_fields,
            "integration_style": session.integration_style,
            "client_token": session.client_token,
        }

    def revoke_payment_method(self, *, user_id: str, payment_method_id: str) -> PaymentMethodRecord:
        try:
            revoked = self.billing_repository.revoke_payment_method(user_id, payment_method_id)
        except KeyError as exc:
            raise ProviderValidationError(str(exc)) from exc
        self.banking_repository.write_audit_log(
            actor_id=user_id,
            action="payment_method.revoked",
            entity_type="payment_method",
            entity_id=payment_method_id,
            details_redacted={
                "provider": revoked.provider,
                "brand": revoked.brand,
                "last4": revoked.last4,
            },
        )
        return revoked

    def get_invoice_pdf_bytes(
        self,
        *,
        user_id: str,
        invoice_id: str,
        customer_email: str | None = None,
    ) -> tuple[InvoiceRecord, bytes]:
        invoice = self.billing_repository.get_invoice(invoice_id)
        if invoice is None or invoice.user_id != user_id:
            raise ProviderValidationError(f"Invoice not found: {invoice_id}")
        sub = self.billing_repository.get_subscription(invoice.subscription_id)
        plan = self.billing_repository.get_plan_by_id(sub.plan_id) if sub else None
        resolved_email = (customer_email or "").strip() or self._resolve_email(user_id)
        pdf_bytes = generate_invoice_pdf(
            invoice,
            plan_name=plan.name if plan else "Subscription",
            customer_email=resolved_email,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
        )
        return invoice, pdf_bytes
