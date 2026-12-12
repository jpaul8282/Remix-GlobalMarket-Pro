from __future__ import annotations

import json
from datetime import datetime, timezone
from typing import Any, Mapping

from app.core.config import StripeConfig
from app.providers.base import (
    CanonicalWebhookEvent,
    CheckoutSessionResult,
    GatewayTransactionStatus,
    PaymentProvider,
    ProviderValidationError,
    RefundResult,
    SignatureVerificationError,
    StoredChargeResult,
)
from app.providers.stripe.gateway_client import HttpStripeGatewayClient, StripeGatewayClient
from app.providers.stripe.signature import (
    verify_stripe_return_signature,
    verify_stripe_webhook_signature,
)


class StripeProvider(PaymentProvider):
    """Stripe implementation of PaymentProvider interchangeable with GlobalPaymentsProvider."""

    name = "stripe"

    def __init__(
        self,
        config: StripeConfig,
        *,
        clock: Any = None,
        gateway_client: StripeGatewayClient | None = None,
    ) -> None:
        self.config = config
        self._clock = clock or (lambda: datetime.now(timezone.utc))
        self.gateway_client = gateway_client or HttpStripeGatewayClient(config)

    def create_topup_checkout(
        self,
        *,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        save_payment_method: bool = False,
        customer_ref: str | None = None,
        metadata: Mapping[str, Any] | None = None,
    ) -> CheckoutSessionResult:
        if not self.config.secret_key:
            raise ProviderValidationError("STRIPE_SECRET_KEY is required")

        code = currency.strip().upper()
        norm_method = method.strip().lower()

        rule = self.config.currency_rules.get(code)
        if rule is None:
            raise ProviderValidationError(f"Unsupported currency: {code}")
        if norm_method not in rule.enabled_methods:
            raise ProviderValidationError(
                f"Payment method '{norm_method}' is not enabled for {code}"
            )
        if amount_minor < rule.min_amount_minor or amount_minor > rule.max_amount_minor:
            raise ProviderValidationError(
                f"Amount {amount_minor} minor units for {code} is outside allowed range "
                f"[{rule.min_amount_minor}, {rule.max_amount_minor}]"
            )
        if code not in self.config.minor_unit_decimals:
            raise ProviderValidationError(f"Unsupported currency decimals configuration for {code}")

        raw = self.gateway_client.create_checkout_session(
            order_id=order_id,
            amount_minor=amount_minor,
            currency=code,
            method=norm_method,
            save_payment_method=save_payment_method,
            customer_ref=customer_ref,
            success_url=self.config.success_url,
            cancel_url=self.config.cancel_url,
            metadata=metadata,
        )
        session_id = str(raw.get("id") or f"cs_test_{order_id}")
        session_url = str(raw.get("url") or f"{self.config.checkout_base_url.rstrip('/')}/{session_id}")
        return CheckoutSessionResult(
            provider=self.name,
            order_id=order_id,
            url=session_url,
            form_fields={
                "session_id": session_id,
                "order_id": order_id,
                "currency": code,
                "amount_minor": str(amount_minor),
            },
            client_token=raw.get("client_secret"),
            integration_style="redirect",
        )

    def verify_webhook(
        self,
        *,
        payload: Mapping[str, Any] | bytes | str,
        headers: Mapping[str, str],
        raw_body: bytes | None = None,
    ) -> CanonicalWebhookEvent:
        if raw_body is None:
            if isinstance(payload, bytes):
                raw_body = payload
            elif isinstance(payload, str):
                raw_body = payload.encode("utf-8")
            else:
                raw_body = json.dumps(dict(payload), separators=(",", ":"), sort_keys=True).encode("utf-8")

        ts_epoch = verify_stripe_webhook_signature(
            raw_body=raw_body,
            headers=headers,
            webhook_secret=self.config.webhook_secret,
            tolerance_seconds=self.config.timestamp_tolerance_seconds,
            now=self._clock(),
        )

        if isinstance(payload, (bytes, str)):
            parsed: Mapping[str, Any] = json.loads(raw_body.decode("utf-8"))
        else:
            parsed = payload

        event_id = str(parsed.get("id") or "").strip()
        event_type = str(parsed.get("type") or "").strip()
        data_obj = (parsed.get("data") or {}).get("object") or {}
        if not isinstance(data_obj, Mapping):
            raise ProviderValidationError("Malformed Stripe webhook event payload")

        metadata = data_obj.get("metadata") or {}
        order_id = str(
            metadata.get("order_id")
            or data_obj.get("client_reference_id")
            or ""
        ).strip()
        if not order_id:
            raise ProviderValidationError("Missing order_id in Stripe webhook event")

        tx_id = str(
            data_obj.get("payment_intent")
            or data_obj.get("id")
            or ""
        ).strip()

        raw_currency = data_obj.get("currency")
        currency = str(raw_currency).strip().upper() if raw_currency else None

        raw_amt = (
            data_obj.get("amount_total")
            if data_obj.get("amount_total") is not None
            else (
                data_obj.get("amount_received")
                if data_obj.get("amount_received") is not None
                else data_obj.get("amount")
            )
        )
        amount_minor = int(raw_amt) if raw_amt is not None else None

        if event_type in {"checkout.session.completed", "payment_intent.succeeded", "charge.succeeded"}:
            pay_status = str(data_obj.get("payment_status") or data_obj.get("status") or "").lower()
            if event_type == "checkout.session.completed" and pay_status == "unpaid":
                result_status = "pending"
            else:
                result_status = "success"
            result_code = "succeeded"
            message = "Stripe payment succeeded"
        elif event_type in {"payment_intent.requires_action"}:
            result_status = "requires_action"
            result_code = "requires_action"
            message = "Customer authentication required"
        elif event_type in {"checkout.session.async_payment_pending"}:
            result_status = "pending"
            result_code = "pending"
            message = "Async payment pending"
        elif event_type in {"charge.dispute.created"}:
            result_status = "disputed"
            result_code = str(data_obj.get("reason") or "disputed")
            message = f"Stripe dispute created: {result_code}"
        else:
            result_status = "failed"
            last_err = data_obj.get("last_payment_error") or {}
            result_code = str(last_err.get("code") or event_type or "payment_failed")
            message = str(last_err.get("message") or "Stripe payment failed")

        saved_pm = self._extract_saved_pm(data_obj, metadata)
        event_key = f"stripe:status_update:{event_id or order_id}:{tx_id or 'notx'}:{event_type}"
        next_action = data_obj.get("next_action") or {}
        action_url = (next_action.get("redirect_to_url") or {}).get("url")

        return CanonicalWebhookEvent(
            provider=self.name,
            channel="status_update",
            event_key=event_key,
            event_type=event_type or f"stripe.{result_status}",
            order_id=order_id,
            gateway_transaction_id=tx_id,
            result_status=result_status,
            result_code=result_code,
            message=message,
            amount_minor=amount_minor,
            currency=currency,
            timestamp=str(ts_epoch),
            saved_payment_method=saved_pm,
            action_url=str(action_url) if action_url else None,
        )

    @staticmethod
    def _extract_saved_pm(
        data_obj: Mapping[str, Any],
        metadata: Mapping[str, Any],
    ) -> dict[str, Any] | None:
        raw_saved = data_obj.get("saved_payment_method")
        if isinstance(raw_saved, Mapping) and raw_saved.get("token"):
            return dict(raw_saved)
        pm_token = str(data_obj.get("payment_method") or "").strip()
        save_flag = str(metadata.get("save_payment_method") or "").lower() == "true" or (
            str(data_obj.get("setup_future_usage") or "") == "off_session"
        )
        if not pm_token or not save_flag:
            return None
        card = ((data_obj.get("payment_method_details") or {}).get("card") or {})
        exp_m = str(card.get("exp_month") or "").zfill(2) if card.get("exp_month") else ""
        exp_y = str(card.get("exp_year") or "")[-2:] if card.get("exp_year") else ""
        return {
            "token": pm_token,
            "payer_ref": str(data_obj.get("customer") or metadata.get("customer_ref") or ""),
            "brand": str(card.get("brand") or "CARD").upper(),
            "last4": str(card.get("last4") or ""),
            "exp_mmyy": f"{exp_m}{exp_y}" if exp_m and exp_y else "",
        }

    def verify_customer_response(
        self,
        *,
        payload: Mapping[str, Any],
        headers: Mapping[str, str] | None = None,
    ) -> CanonicalWebhookEvent:
        ts_epoch = verify_stripe_return_signature(
            payload,
            webhook_secret=self.config.webhook_secret,
            tolerance_seconds=self.config.timestamp_tolerance_seconds,
            now=self._clock(),
        )
        order_id = str(payload.get("order_id", "") or "").strip()
        session_id = str(payload.get("session_id", "") or "").strip()
        canceled = str(payload.get("canceled", "") or "").lower() == "true"
        requires_action = str(payload.get("requires_action", "") or "").lower() == "true"

        if canceled:
            status = "failed"
            msg = "Customer canceled Stripe Checkout"
        elif requires_action:
            status = "requires_action"
            msg = "Customer authentication required"
        else:
            status = "processing"
            msg = "Payment confirmation is being processed"

        return CanonicalWebhookEvent(
            provider=self.name,
            channel="customer_return",
            event_key=f"stripe:customer_return:{order_id}:{session_id or 'nosess'}:{ts_epoch}",
            event_type=f"stripe.customer_return.{status}",
            order_id=order_id,
            gateway_transaction_id=session_id,
            result_status=status,
            result_code=status,
            message=msg,
            amount_minor=None,
            currency=None,
            timestamp=str(ts_epoch),
        )

    def get_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> GatewayTransactionStatus:
        raw = self.gateway_client.retrieve_transaction_status(
            order_id=order_id,
            gateway_transaction_id=gateway_transaction_id,
        )
        raw_status = str(raw.get("status") or "processing").lower()
        tx_id = str(raw.get("id") or raw.get("payment_intent") or gateway_transaction_id or "")
        if raw_status == "succeeded":
            norm_status = "succeeded"
        elif raw_status in {"processing", "requires_confirmation", "requires_capture"}:
            norm_status = "pending"
        elif raw_status == "requires_action":
            norm_status = "requires_action"
        elif raw_status == "refunded":
            norm_status = "refunded"
        elif raw_status == "disputed":
            norm_status = "disputed"
        else:
            norm_status = "failed"

        raw_currency = raw.get("currency")
        currency = str(raw_currency).upper() if raw_currency else None
        raw_amount = raw.get("amount_minor") if raw.get("amount_minor") is not None else raw.get("amount")
        amount_minor = int(raw_amount) if raw_amount is not None else None
        last_err = raw.get("last_payment_error") or {}

        return GatewayTransactionStatus(
            provider=self.name,
            order_id=order_id,
            gateway_transaction_id=tx_id,
            status=norm_status,
            amount_minor=amount_minor,
            currency=currency,
            raw_code=str(last_err.get("code") or raw_status),
            message=str(last_err.get("message") or raw_status),
        )

    def refund_payment(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        reason: str = "requested_by_admin",
    ) -> RefundResult:
        if amount_minor <= 0:
            raise ProviderValidationError("Refund amount_minor must be positive")
        raw = self.gateway_client.create_refund(
            order_id=order_id,
            gateway_transaction_id=gateway_transaction_id,
            amount_minor=amount_minor,
            currency=currency.upper(),
            idempotency_key=idempotency_key,
            reason=reason,
        )
        raw_status = str(raw.get("status") or "failed").lower()
        norm_status = "succeeded" if raw_status in {"succeeded", "pending"} and not raw.get("error") else "failed"
        refund_id = str(raw.get("id") or raw.get("gateway_refund_id") or "")
        err_msg = str((raw.get("error") or {}).get("message") or raw.get("failure_reason") or raw_status)
        return RefundResult(
            provider=self.name,
            order_id=order_id,
            gateway_refund_id=refund_id,
            status=norm_status,
            amount_minor=amount_minor,
            currency=currency.upper(),
            message=err_msg,
        )

    def charge_stored_method(
        self,
        *,
        order_id: str,
        payment_method_token: str,
        customer_ref: str | None,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        method: str = "card",
        initiator: str = "merchant",
        stored_credential_reason: str = "recurring",
    ) -> StoredChargeResult:
        norm_method = (method or "card").strip().lower()
        code = currency.strip().upper()
        if norm_method == "ideal" and not self.config.ideal_recurring_enabled:
            raise ProviderValidationError(
                "Recurring iDEAL is disabled (GP_IDEAL_RECURRING=false); use a stored card token"
            )
        if not payment_method_token.strip():
            raise ProviderValidationError("payment_method_token is required")
        if amount_minor <= 0:
            raise ProviderValidationError("amount_minor must be positive")

        raw = self.gateway_client.charge_payment_intent(
            order_id=order_id,
            payment_method_token=payment_method_token,
            customer_ref=customer_ref,
            amount_minor=amount_minor,
            currency=code,
            idempotency_key=idempotency_key,
            method=norm_method,
            initiator=initiator,
        )
        raw_status = str(raw.get("status") or "failed").lower()
        tx_id = str(raw.get("id") or "")
        if raw_status == "succeeded":
            return StoredChargeResult(
                provider=self.name,
                order_id=order_id,
                gateway_transaction_id=tx_id,
                status="succeeded",
                amount_minor=amount_minor,
                currency=code,
            )
        if raw_status == "requires_action":
            next_action = raw.get("next_action") or {}
            action_url = (next_action.get("redirect_to_url") or {}).get("url") or raw.get("challenge_url")
            return StoredChargeResult(
                provider=self.name,
                order_id=order_id,
                gateway_transaction_id=tx_id,
                status="requires_action",
                amount_minor=amount_minor,
                currency=code,
                failure_code="authentication_required",
                failure_message="3D Secure authentication required",
                requires_action_url=str(action_url) if action_url else None,
            )
        last_err = raw.get("last_payment_error") or raw.get("error") or {}
        return StoredChargeResult(
            provider=self.name,
            order_id=order_id,
            gateway_transaction_id=tx_id,
            status="failed",
            amount_minor=amount_minor,
            currency=code,
            failure_code=str(last_err.get("code") or "declined"),
            failure_message=str(last_err.get("message") or raw.get("message") or "Payment declined"),
        )
