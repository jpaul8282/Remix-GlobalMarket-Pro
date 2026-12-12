from __future__ import annotations

import json
import urllib.error
import urllib.request
from typing import Any, Mapping, Protocol

from app.core.config import GlobalPaymentsConfig
from app.providers.base import PaymentProviderError
from app.providers.globalpayments.mapping import format_gateway_amount
from app.providers.globalpayments.signature import compute_hpp_request_signature, format_gp_timestamp


class GatewayTransportError(PaymentProviderError):
    """Raised when the remote Global Payments HTTP endpoint times out or returns 5xx/transport error."""


class GlobalPaymentsGatewayClient(Protocol):
    def query_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> dict[str, Any]: ...

    def submit_refund(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        reason: str,
    ) -> dict[str, Any]: ...

    def charge_stored_token(
        self,
        *,
        order_id: str,
        payment_method_token: str,
        customer_ref: str | None,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        initiator: str,
        stored_credential_reason: str,
    ) -> dict[str, Any]: ...


class HttpGlobalPaymentsGatewayClient:
    """Real HTTP JSON/signed gateway client for Global Payments status, refund, and MIT charges."""

    def __init__(self, config: GlobalPaymentsConfig, *, timeout_seconds: float = 10.0) -> None:
        self.config = config
        self.timeout_seconds = timeout_seconds

    def _base_api_url(self) -> str:
        # When GP_BASE_URL points at a custom sandbox/mock server (e.g. http://127.0.0.1:PORT/pay),
        # derive the sibling API root cleanly while preserving https GP-API URL in real environments.
        if self.config.base_url.startswith("http://127.0.0.1") or self.config.base_url.startswith("http://localhost"):
            return self.config.base_url.rsplit("/", 1)[0]
        return self.config.gpapi_base_url.rstrip("/")

    def _post_json(
        self,
        path: str,
        payload: Mapping[str, Any],
        *,
        idempotency_key: str | None = None,
    ) -> dict[str, Any]:
        url = f"{self._base_api_url()}/{path.lstrip('/')}"
        raw = json.dumps(dict(payload)).encode("utf-8")
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
        }
        if idempotency_key:
            headers["X-GP-Idempotency"] = idempotency_key
        if self.config.app_id:
            headers["X-GP-App-Id"] = self.config.app_id

        req = urllib.request.Request(url, data=raw, headers=headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_seconds) as resp:
                body = resp.read().decode("utf-8")
                return json.loads(body) if body else {}
        except urllib.error.HTTPError as exc:
            body_text = exc.read().decode("utf-8", errors="replace")
            if exc.code >= 500:
                raise GatewayTransportError(f"Gateway HTTP {exc.code}: {body_text}") from exc
            try:
                return json.loads(body_text)
            except Exception as parse_exc:
                raise PaymentProviderError(f"Gateway HTTP {exc.code}: {body_text}") from parse_exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise GatewayTransportError(f"Gateway transport/timeout failure: {exc}") from exc

    def query_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> dict[str, Any]:
        ts = format_gp_timestamp()
        sig = compute_hpp_request_signature(
            timestamp=ts,
            merchant_id=self.config.merchant_id,
            order_id=order_id,
            amount="0",
            currency="EUR",
            shared_secret=self.config.shared_secret,
            algorithm=self.config.signature_algorithm,
        )
        return self._post_json(
            "/transactions/status",
            {
                "merchant_id": self.config.merchant_id,
                "account": self.config.account,
                "order_id": order_id,
                "gateway_transaction_id": gateway_transaction_id,
                "timestamp": ts,
                "signature": sig,
            },
        )

    def submit_refund(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        reason: str,
    ) -> dict[str, Any]:
        ts = format_gp_timestamp()
        amount_str = format_gateway_amount(amount_minor, currency, self.config.minor_unit_decimals)
        sig = compute_hpp_request_signature(
            timestamp=ts,
            merchant_id=self.config.merchant_id,
            order_id=order_id,
            amount=amount_str,
            currency=currency.upper(),
            shared_secret=self.config.shared_secret,
            algorithm=self.config.signature_algorithm,
        )
        return self._post_json(
            "/transactions/refund",
            {
                "merchant_id": self.config.merchant_id,
                "account": self.config.account,
                "order_id": order_id,
                "gateway_transaction_id": gateway_transaction_id,
                "amount": amount_str,
                "currency": currency.upper(),
                "reason": reason,
                "timestamp": ts,
                "signature": sig,
            },
            idempotency_key=idempotency_key,
        )

    def charge_stored_token(
        self,
        *,
        order_id: str,
        payment_method_token: str,
        customer_ref: str | None,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        initiator: str,
        stored_credential_reason: str,
    ) -> dict[str, Any]:
        ts = format_gp_timestamp()
        amount_str = format_gateway_amount(amount_minor, currency, self.config.minor_unit_decimals)
        sig = compute_hpp_request_signature(
            timestamp=ts,
            merchant_id=self.config.merchant_id,
            order_id=order_id,
            amount=amount_str,
            currency=currency.upper(),
            shared_secret=self.config.shared_secret,
            algorithm=self.config.signature_algorithm,
        )
        return self._post_json(
            "/transactions/charge-token",
            {
                "merchant_id": self.config.merchant_id,
                "account": self.config.account,
                "order_id": order_id,
                "payment_method_token": payment_method_token,
                "payer_ref": customer_ref,
                "amount": amount_str,
                "currency": currency.upper(),
                "initiator": initiator,
                "stored_credential_reason": stored_credential_reason,
                "timestamp": ts,
                "signature": sig,
            },
            idempotency_key=idempotency_key,
        )
