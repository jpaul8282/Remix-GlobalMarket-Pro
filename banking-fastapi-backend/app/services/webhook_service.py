from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Any, Mapping

from app.core.config import GlobalPaymentsConfig
from app.core.redaction import redact_payload
from app.providers.base import (
    CanonicalWebhookEvent,
    PaymentProvider,
    ProviderValidationError,
    SignatureVerificationError,
)
from app.providers.globalpayments.ip_allowlist import is_ip_allowed
from app.storage.billing_repository import BillingRepository
from app.storage.repository import BankingRepository

logger = logging.getLogger(__name__)


class WebhookForbiddenError(Exception):
    """Raised when webhook source IP is not on the allowlist."""


class WebhookMismatchError(ProviderValidationError):
    """Raised when amount, currency, or order_id disagrees with the stored payment."""


@dataclass(frozen=True)
class WebhookOutcome:
    status: str  # "settled" | "already_settled" | "duplicate_ignored" | "failed" | "requires_action" | "disputed" | "ignored"
    order_id: str
    event_key: str


@dataclass(frozen=True)
class CustomerReturnOutcome:
    ui_state: str  # "processing" | "failed" | "requires_action"
    order_id: str
    gateway_transaction_id: str
    message: str


class GlobalPaymentsWebhookService:
    """Orchestrates verified status updates (server-to-server) and customer return UI state."""

    def __init__(
        self,
        *,
        provider: PaymentProvider,
        repository: BankingRepository,
        config: GlobalPaymentsConfig,
        billing_repository: BillingRepository | None = None,
        allowed_ips: tuple[str, ...] | None = None,
        compliance_service: Any = None,
    ) -> None:
        self.provider = provider
        self.repository = repository
        self.config = config
        self.billing_repository = billing_repository
        self.compliance_service = compliance_service
        self.allowed_ips = (
            allowed_ips
            if allowed_ips is not None
            else (config.webhook_allowed_ips if provider.name == "globalpayments" else ())
        )

    def process_status_update(
        self,
        *,
        payload: Mapping[str, Any] | bytes | str,
        headers: Mapping[str, str],
        raw_body: bytes | None = None,
        client_ip: str | None = None,
    ) -> WebhookOutcome:
        if not is_ip_allowed(client_ip, self.allowed_ips):
            self.repository.write_audit_log(
                actor_id="system:webhook",
                action="webhook.rejected_ip",
                entity_type="webhook",
                entity_id=self.provider.name,
                ip_address=client_ip,
                details_redacted={"reason": "source_ip_not_allowlisted"},
            )
            raise WebhookForbiddenError("Webhook source IP is not allowlisted")

        redacted = redact_payload(payload) if isinstance(payload, Mapping) else {"raw_bytes": len(raw_body or b"")}

        # 1. Verify digital signature + timestamp window
        try:
            event: CanonicalWebhookEvent = self.provider.verify_webhook(
                payload=payload,
                headers=headers,
                raw_body=raw_body,
            )
        except SignatureVerificationError as exc:
            self.repository.write_audit_log(
                actor_id="system:webhook",
                action="webhook.rejected_signature",
                entity_type="webhook",
                entity_id=self.provider.name,
                ip_address=client_ip,
                details_redacted={"error": str(exc), "payload": redacted},
            )
            raise

        # 2. Validate order_id, amount_minor, currency match the stored payment record BEFORE dedup insert
        payment = self.repository.get_payment_by_order_id(event.order_id)
        if payment is None:
            self.repository.write_audit_log(
                actor_id="system:webhook",
                action="webhook.rejected_mismatch",
                entity_type="payment",
                entity_id=event.order_id,
                ip_address=client_ip,
                details_redacted={"error": f"Unknown order_id: {event.order_id}", "event_key": event.event_key},
            )
            raise WebhookMismatchError(f"Unknown order_id in status update: {event.order_id}")

        if event.currency is not None and event.currency != payment.currency:
            err = f"Currency mismatch for order_id={event.order_id}: expected {payment.currency}, got {event.currency}"
            self.repository.write_audit_log(
                actor_id="system:webhook",
                action="webhook.rejected_mismatch",
                entity_type="payment",
                entity_id=event.order_id,
                ip_address=client_ip,
                details_redacted={"error": err, "event_key": event.event_key},
            )
            raise WebhookMismatchError(err)

        if event.amount_minor is not None and event.amount_minor != payment.amount_minor:
            err = f"Amount mismatch for order_id={event.order_id}: expected {payment.amount_minor}, got {event.amount_minor}"
            self.repository.write_audit_log(
                actor_id="system:webhook",
                action="webhook.rejected_mismatch",
                entity_type="payment",
                entity_id=event.order_id,
                ip_address=client_ip,
                details_redacted={"error": err, "event_key": event.event_key},
            )
            raise WebhookMismatchError(err)

        # 3. Replay / duplicate guard via unique event_key in gp_events
        inserted = self.repository.record_gp_event(
            event_key=event.event_key,
            order_id=event.order_id,
            gateway_transaction_id=event.gateway_transaction_id,
            channel="status_update",
            event_type=event.event_type,
            result_code=event.result_code,
            verified=True,
            processing_status="received",
            raw_payload_redacted=redacted,
        )
        if not inserted:
            logger.info("Duplicate Global Payments event ignored: order_id=%s", event.order_id)
            return WebhookOutcome(
                status="duplicate_ignored",
                order_id=event.order_id,
                event_key=event.event_key,
            )

        # 4. Apply atomic settlement inside single DB transaction
        try:
            if event.result_status == "disputed":
                dispute_amt = event.amount_minor or payment.amount_minor
                self.repository.open_dispute_and_freeze(
                    payment_id=payment.id,
                    gateway_dispute_id=event.gateway_transaction_id or f"DISP-{event.order_id}",
                    amount_minor=dispute_amt,
                    reason=event.message or "Gateway chargeback notification",
                    source="webhook",
                    actor_id="system:webhook",
                )
                return WebhookOutcome(
                    status="disputed",
                    order_id=event.order_id,
                    event_key=event.event_key,
                )

            outcome_status = self.repository.apply_verified_topup_result(
                order_id=event.order_id,
                gateway_transaction_id=event.gateway_transaction_id,
                result_status=event.result_status,
                failure_code=event.result_code if event.result_status != "success" else None,
                failure_message=event.message if event.result_status != "success" else None,
                event_key=event.event_key,
                raw_payload_redacted=redacted,
            )

            if outcome_status == "settled" and self.compliance_service is not None:
                self.compliance_service.evaluate_payment(payment)

            if event.result_status == "success" and self.billing_repository is not None:
                saved_pm_id: str | None = None
                if event.saved_payment_method and event.saved_payment_method.get("token"):
                    pm_info = event.saved_payment_method
                    saved_pm = self.billing_repository.save_payment_method(
                        user_id=payment.user_id,
                        provider=payment.provider,
                        token=str(pm_info["token"]),
                        payer_ref=str(pm_info.get("payer_ref") or f"payer_{payment.user_id}"),
                        method=payment.method,
                        brand=str(pm_info.get("brand") or "CARD"),
                        last4=str(pm_info.get("last4") or ""),
                        exp_mmyy=str(pm_info.get("exp_mmyy") or ""),
                        consent_given=True,
                        set_default=True,
                    )
                    saved_pm_id = saved_pm.id
                    self.repository.write_audit_log(
                        actor_id="system:webhook",
                        action="payment_method.tokenized",
                        entity_type="payment_method",
                        entity_id=saved_pm.id,
                        details_redacted={
                            "user_id": payment.user_id,
                            "provider": payment.provider,
                            "brand": saved_pm.brand,
                            "last4": saved_pm.last4,
                            "method": saved_pm.method,
                        },
                    )
                linked_invoice = self.billing_repository.get_invoice_by_order_id(event.order_id)
                if linked_invoice is not None and linked_invoice.status != "paid":
                    from datetime import datetime, timedelta, timezone

                    now_ts = datetime.now(timezone.utc)
                    self.billing_repository.update_invoice(
                        linked_invoice.id,
                        status="paid",
                        gateway_transaction_id=event.gateway_transaction_id,
                        paid_at=now_ts,
                    )
                    sub = self.billing_repository.get_subscription(linked_invoice.subscription_id)
                    if sub is not None:
                        plan = self.billing_repository.get_plan_by_id(sub.plan_id)
                        days = 365 if (plan and plan.interval == "annual") else 30
                        self.billing_repository.update_subscription(
                            sub.id,
                            status="active",
                            payment_method_id=saved_pm_id or sub.payment_method_id,
                            current_period_start=now_ts,
                            current_period_end=now_ts + timedelta(days=days),
                            grace_until=None,
                            retry_count=0,
                            first_failed_at=None,
                            next_retry_at=None,
                            last_invoice_id=linked_invoice.id,
                        )

            return WebhookOutcome(
                status=outcome_status,
                order_id=event.order_id,
                event_key=event.event_key,
            )
        except Exception as exc:
            # Unexpected DB/transient error on a verified webhook -> dead-letter queue for retry with backoff
            self.repository.enqueue_dead_letter(
                event_key=event.event_key,
                channel="status_update",
                payload_redacted=redacted,
                error_message=str(exc),
            )
            logger.error("Dead-lettered verified GP event %s: %s", event.event_key, exc)
            raise

    def process_customer_return(
        self,
        *,
        payload: Mapping[str, Any],
        headers: Mapping[str, str] | None = None,
        client_ip: str | None = None,
    ) -> CustomerReturnOutcome:
        """Verify customer return signature and ONLY report UI state. Never credits balance."""
        redacted = redact_payload(payload)
        event = self.provider.verify_customer_response(payload=payload, headers=headers)

        self.repository.record_gp_event(
            event_key=event.event_key,
            order_id=event.order_id,
            gateway_transaction_id=event.gateway_transaction_id,
            channel="customer_return",
            event_type=event.event_type,
            result_code=event.result_code,
            verified=True,
            processing_status="processed",
            raw_payload_redacted=redacted,
        )

        # Even if gateway result_status == "success", customer return only renders "processing"
        # until the authoritative server-to-server Status Update URL settles the account.
        if event.result_status == "requires_action":
            ui_state = "requires_action"
        elif event.result_status == "failed":
            ui_state = "failed"
        else:
            ui_state = "processing"

        return CustomerReturnOutcome(
            ui_state=ui_state,
            order_id=event.order_id,
            gateway_transaction_id=event.gateway_transaction_id,
            message="Payment confirmation is being processed" if ui_state == "processing" else event.message,
        )

    def retry_due_dead_letters(self) -> int:
        """Retry verified events stored in gp_dead_letter_events when due."""
        due = self.repository.list_due_dead_letters()
        resolved_count = 0
        for item in due:
            try:
                raw_payload = item.payload_redacted
                data_obj = ((raw_payload.get("data") or {}).get("object") or {}) if isinstance(raw_payload.get("data"), Mapping) else {}
                order_id = str(
                    raw_payload.get("ORDER_ID")
                    or raw_payload.get("reference")
                    or (data_obj.get("metadata") or {}).get("order_id")
                    or data_obj.get("client_reference_id")
                    or ""
                )
                tx_id = str(
                    raw_payload.get("PASREF")
                    or raw_payload.get("id")
                    or data_obj.get("payment_intent")
                    or data_obj.get("id")
                    or ""
                )
                result_code = str(
                    raw_payload.get("RESULT")
                    or raw_payload.get("status")
                    or data_obj.get("status")
                    or raw_payload.get("type")
                    or ""
                )
                if not order_id or not tx_id:
                    raise ValueError("Missing order_id or transaction_id in dead-letter payload")
                result_status = (
                    "success"
                    if result_code
                    in {
                        "00",
                        "CAPTURED",
                        "SETTLED",
                        "succeeded",
                        "paid",
                        "payment_intent.succeeded",
                        "checkout.session.completed",
                    }
                    else "failed"
                )
                self.repository.apply_verified_topup_result(
                    order_id=order_id,
                    gateway_transaction_id=tx_id,
                    result_status=result_status,
                    event_key=item.event_key,
                    raw_payload_redacted=raw_payload,
                )
                self.repository.mark_dead_letter_retry(item.id, resolved=True)
                resolved_count += 1
            except Exception as exc:
                self.repository.mark_dead_letter_retry(item.id, resolved=False, error_message=str(exc))
        return resolved_count
