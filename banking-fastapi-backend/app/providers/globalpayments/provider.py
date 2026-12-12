from __future__ import annotations

import json
from datetime import datetime, timezone
from typing import Any, Mapping

from app.core.config import GlobalPaymentsConfig
from app.providers.base import (
    CanonicalWebhookEvent,
    CheckoutSessionResult,
    GatewayTransactionStatus,
    PaymentProvider,
    PaymentProviderError,
    ProviderValidationError,
    RefundResult,
    SignatureVerificationError,
    StoredChargeResult,
)
from app.providers.globalpayments.gateway_client import (
    GlobalPaymentsGatewayClient,
    HttpGlobalPaymentsGatewayClient,
)
from app.providers.globalpayments.mapping import (
    GPAPI_FIELDS,
    HPP_FIELDS,
    extract_hpp_saved_payment_method,
    map_gpapi_status,
    map_hpp_result_to_status,
    parse_gateway_amount,
)
from app.providers.globalpayments.signature import (
    verify_gpapi_webhook_signature,
    verify_hpp_callback_signature,
)


class GlobalPaymentsProvider(PaymentProvider):
    """Global Payments implementation of PaymentProvider supporting HPP & GP-API styles."""

    name = "globalpayments"

    def __init__(
        self,
        config: GlobalPaymentsConfig,
        *,
        clock: Any = None,
        gateway_client: GlobalPaymentsGatewayClient | None = None,
    ) -> None:
        self.config = config
        self._clock = clock or (lambda: datetime.now(timezone.utc))
        self.gateway_client = gateway_client or HttpGlobalPaymentsGatewayClient(config)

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

        from app.providers.globalpayments.mapping import (
            METHOD_TO_GP_PM_METHODS,
            format_gateway_amount,
        )
        from app.providers.globalpayments.signature import (
            compute_hpp_request_signature,
            format_gp_timestamp,
        )

        amount_str = format_gateway_amount(amount_minor, code, self.config.minor_unit_decimals)
        timestamp = format_gp_timestamp(self._clock())

        if self.config.integration_style == "hosted_fields":
            if not self.config.app_id or not self.config.app_key:
                raise ProviderValidationError("GP_APP_ID / GP_APP_KEY not configured for hosted_fields")
            return CheckoutSessionResult(
                provider=self.name,
                order_id=order_id,
                url=f"{self.config.gpapi_base_url.rstrip('/')}/transactions",
                form_fields={
                    "reference": order_id,
                    "amount": amount_str,
                    "currency": code,
                    "payment_method": norm_method,
                    "return_url": self.config.response_url,
                    "status_url": self.config.status_url,
                    "environment": self.config.environment,
                },
                client_token=f"gp_hf_{order_id}_{timestamp}",
                integration_style="hosted_fields",
            )

        if not self.config.merchant_id or not self.config.shared_secret:
            raise ProviderValidationError("GP_MERCHANT_ID and GP_SHARED_SECRET are required for HPP")

        pm_methods = METHOD_TO_GP_PM_METHODS.get(norm_method, norm_method)
        sig = compute_hpp_request_signature(
            timestamp=timestamp,
            merchant_id=self.config.merchant_id,
            order_id=order_id,
            amount=amount_str,
            currency=code,
            shared_secret=self.config.shared_secret,
            algorithm=self.config.signature_algorithm,
        )

        sig_field = (
            HPP_FIELDS.signature_sha256
            if self.config.signature_algorithm == "sha256"
            else HPP_FIELDS.signature_sha1
        )
        fields: dict[str, str] = {
            HPP_FIELDS.merchant_id: self.config.merchant_id,
            HPP_FIELDS.account: self.config.account,
            HPP_FIELDS.order_id: order_id,
            HPP_FIELDS.amount: amount_str,
            HPP_FIELDS.currency: code,
            HPP_FIELDS.timestamp: timestamp,
            HPP_FIELDS.auto_settle_flag: "1",
            HPP_FIELDS.hpp_version: "2",
            HPP_FIELDS.hpp_lang: str((metadata or {}).get("lang", "EN")).upper(),
            HPP_FIELDS.response_url: self.config.response_url,
            HPP_FIELDS.status_url: self.config.status_url,
            HPP_FIELDS.pm_methods: pm_methods,
            sig_field: sig,
        }

        if save_payment_method:
            fields[HPP_FIELDS.card_storage_enable] = "1"
            fields[HPP_FIELDS.offer_save_card] = "0"
            fields[HPP_FIELDS.payer_exist] = "1" if customer_ref else "0"
            if customer_ref:
                fields[HPP_FIELDS.payer_ref] = customer_ref
            fields[HPP_FIELDS.challenge_indicator] = "CHALLENGE_MANDATE"
            fields[HPP_FIELDS.stored_credential_type] = "recurring"
            fields[HPP_FIELDS.stored_credential_initiator] = "cardholder"
            fields[HPP_FIELDS.stored_credential_sequence] = "first"

        return CheckoutSessionResult(
            provider=self.name,
            order_id=order_id,
            url=self.config.base_url,
            form_fields=fields,
            integration_style="hpp",
        )

    def verify_webhook(
        self,
        *,
        payload: Mapping[str, Any] | bytes | str,
        headers: Mapping[str, str],
        raw_body: bytes | None = None,
    ) -> CanonicalWebhookEvent:
        """Verify an asynchronous Status Update URL or GP-API webhook."""
        if self.config.integration_style == "hosted_fields":
            return self._verify_gpapi_webhook(payload=payload, headers=headers, raw_body=raw_body)
        return self._verify_hpp_event(payload=payload, channel="status_update")

    def verify_customer_response(
        self,
        *,
        payload: Mapping[str, Any],
        headers: Mapping[str, str] | None = None,
    ) -> CanonicalWebhookEvent:
        """Verify customer browser return parameters (`MERCHANT_RESPONSE_URL`)."""
        return self._verify_hpp_event(payload=payload, channel="customer_return")

    def _verify_hpp_event(
        self,
        *,
        payload: Mapping[str, Any] | bytes | str,
        channel: str,
    ) -> CanonicalWebhookEvent:
        if not isinstance(payload, Mapping):
            raise SignatureVerificationError("Expected form/JSON mapping for HPP callback")

        verify_hpp_callback_signature(
            payload,
            shared_secret=self.config.shared_secret,
            expected_merchant_id=self.config.merchant_id or None,
            algorithm=self.config.signature_algorithm,
            tolerance_seconds=self.config.timestamp_tolerance_seconds,
            now=self._clock(),
        )

        order_id = str(payload.get(HPP_FIELDS.order_id, "") or "").strip()
        if not order_id:
            raise ProviderValidationError("Missing ORDER_ID in Global Payments callback")

        pasref = str(payload.get(HPP_FIELDS.pasref, "") or "").strip()
        result_code = str(payload.get(HPP_FIELDS.result, "") or "").strip()
        message = str(payload.get(HPP_FIELDS.message, "") or "").strip()
        auth_code = str(payload.get(HPP_FIELDS.authcode, "") or "").strip()
        timestamp = str(payload.get(HPP_FIELDS.timestamp, "") or "").strip()

        raw_currency = payload.get(HPP_FIELDS.currency)
        currency = str(raw_currency).strip().upper() if raw_currency else None

        amount_minor: int | None = None
        if payload.get(HPP_FIELDS.amount) is not None and currency:
            amount_minor = parse_gateway_amount(
                payload.get(HPP_FIELDS.amount),
                currency,
                self.config.minor_unit_decimals,
            )

        status = map_hpp_result_to_status(result_code, message)
        saved_pm = extract_hpp_saved_payment_method(payload)
        event_key = f"gp:{channel}:{order_id}:{pasref or 'nopasref'}:{result_code}:{timestamp}"

        return CanonicalWebhookEvent(
            provider=self.name,
            channel=channel,
            event_key=event_key,
            event_type=f"hpp.{channel}.{status}",
            order_id=order_id,
            gateway_transaction_id=pasref,
            result_status=status,
            result_code=result_code,
            message=message,
            amount_minor=amount_minor,
            currency=currency,
            timestamp=timestamp,
            auth_code=auth_code,
            saved_payment_method=saved_pm,
        )

    def _verify_gpapi_webhook(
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
                raw_body = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode("utf-8")

        verify_gpapi_webhook_signature(
            raw_body=raw_body,
            headers=headers,
            app_key=self.config.app_key,
        )

        if isinstance(payload, (bytes, str)):
            parsed: Mapping[str, Any] = json.loads(raw_body.decode("utf-8"))
        else:
            parsed = payload

        tx_id = str(parsed.get(GPAPI_FIELDS.id_field, "") or "").strip()
        order_id = str(parsed.get(GPAPI_FIELDS.reference_field, "") or "").strip()
        if not order_id:
            raise ProviderValidationError("Missing reference (order_id) in GP-API webhook")

        raw_status = str(parsed.get(GPAPI_FIELDS.status_field, "") or "")
        status = map_gpapi_status(raw_status)
        currency = str(parsed.get(GPAPI_FIELDS.currency_field, "") or "").upper() or None
        amount_minor: int | None = None
        if parsed.get(GPAPI_FIELDS.amount_field) is not None and currency:
            amount_minor = parse_gateway_amount(
                parsed.get(GPAPI_FIELDS.amount_field),
                currency,
                self.config.minor_unit_decimals,
            )

        timestamp = str(parsed.get(GPAPI_FIELDS.timestamp_field, "") or "")
        result_code = str(
            (parsed.get(GPAPI_FIELDS.action_field) or {}).get(GPAPI_FIELDS.result_code_field, raw_status)
        )
        event_key = f"gp:gpapi:{order_id}:{tx_id or 'notx'}:{raw_status}:{timestamp}"

        return CanonicalWebhookEvent(
            provider=self.name,
            channel="status_update",
            event_key=event_key,
            event_type=f"gpapi.{status}",
            order_id=order_id,
            gateway_transaction_id=tx_id,
            result_status=status,
            result_code=result_code,
            message=raw_status,
            amount_minor=amount_minor,
            currency=currency,
            timestamp=timestamp,
        )

    def get_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> GatewayTransactionStatus:
        raw = self.gateway_client.query_transaction_status(
            order_id=order_id,
            gateway_transaction_id=gateway_transaction_id,
        )
        raw_status = str(raw.get("status") or raw.get(HPP_FIELDS.result) or "pending")
        raw_code = str(raw.get("result_code") or raw.get(HPP_FIELDS.result) or "")
        message = str(raw.get("message") or raw.get(HPP_FIELDS.message) or raw_status)
        tx_id = str(raw.get("gateway_transaction_id") or raw.get("pasref") or gateway_transaction_id or "")

        if raw_code in {"00"} or raw_status.lower() in {"succeeded", "settled", "captured", "success"}:
            norm_status = "succeeded"
        elif raw_status.lower() in {"pending", "processing", "initiated"}:
            norm_status = "pending"
        elif raw_status.lower() in {"requires_action", "challenge_required"}:
            norm_status = "requires_action"
        elif raw_status.lower() in {"refunded"}:
            norm_status = "refunded"
        elif raw_status.lower() in {"disputed", "chargeback"}:
            norm_status = "disputed"
        else:
            norm_status = "failed"

        currency = str(raw.get("currency") or "").upper() or None
        amount_minor: int | None = None
        if raw.get("amount_minor") is not None:
            amount_minor = int(raw["amount_minor"])
        elif raw.get("amount") is not None and currency:
            amount_minor = parse_gateway_amount(raw["amount"], currency, self.config.minor_unit_decimals)

        return GatewayTransactionStatus(
            provider=self.name,
            order_id=order_id,
            gateway_transaction_id=tx_id,
            status=norm_status,
            amount_minor=amount_minor,
            currency=currency,
            raw_code=raw_code,
            message=message,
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
        raw = self.gateway_client.submit_refund(
            order_id=order_id,
            gateway_transaction_id=gateway_transaction_id,
            amount_minor=amount_minor,
            currency=currency.upper(),
            idempotency_key=idempotency_key,
            reason=reason,
        )
        raw_status = str(raw.get("status") or raw.get(HPP_FIELDS.result) or "failed")
        norm_status = (
            "succeeded"
            if raw_status in {"00", "succeeded", "refunded", "SUCCESS", "CAPTURED"}
            else "failed"
        )
        refund_id = str(raw.get("gateway_refund_id") or raw.get("pasref") or raw.get("id") or "")
        return RefundResult(
            provider=self.name,
            order_id=order_id,
            gateway_refund_id=refund_id,
            status=norm_status,
            amount_minor=amount_minor,
            currency=currency.upper(),
            message=str(raw.get("message") or raw_status),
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

        raw = self.gateway_client.charge_stored_token(
            order_id=order_id,
            payment_method_token=payment_method_token,
            customer_ref=customer_ref,
            amount_minor=amount_minor,
            currency=code,
            idempotency_key=idempotency_key,
            initiator=initiator,
            stored_credential_reason=stored_credential_reason,
        )
        raw_status = str(raw.get("status") or raw.get(HPP_FIELDS.result) or "failed")
        raw_code = str(raw.get("result_code") or raw.get(HPP_FIELDS.result) or "")
        message = str(raw.get("message") or raw.get(HPP_FIELDS.message) or raw_status)
        tx_id = str(raw.get("gateway_transaction_id") or raw.get("pasref") or raw.get("id") or "")

        norm_lower = raw_status.strip().lower()
        if raw_code == "00" or norm_lower in {"succeeded", "captured", "settled", "success"}:
            return StoredChargeResult(
                provider=self.name,
                order_id=order_id,
                gateway_transaction_id=tx_id,
                status="succeeded",
                amount_minor=amount_minor,
                currency=code,
            )
        if raw_code in {"01", "110", "3DS_REQUIRED"} or norm_lower in {
            "requires_action",
            "challenge_required",
        }:
            return StoredChargeResult(
                provider=self.name,
                order_id=order_id,
                gateway_transaction_id=tx_id,
                status="requires_action",
                amount_minor=amount_minor,
                currency=code,
                failure_code=raw_code or "3DS_REQUIRED",
                failure_message=message,
                requires_action_url=str(raw.get("challenge_url") or raw.get("action_url") or "") or None,
            )
        return StoredChargeResult(
            provider=self.name,
            order_id=order_id,
            gateway_transaction_id=tx_id,
            status="failed",
            amount_minor=amount_minor,
            currency=code,
            failure_code=raw_code or "declined",
            failure_message=message,
        )
