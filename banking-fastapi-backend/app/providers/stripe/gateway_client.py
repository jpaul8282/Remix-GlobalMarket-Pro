from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Mapping, Protocol

from app.core.config import StripeConfig
from app.providers.base import PaymentProviderError


class StripeTransportError(PaymentProviderError):
    """Raised when the remote Stripe HTTP endpoint times out or returns 5xx/transport error."""


class StripeGatewayClient(Protocol):
    def create_checkout_session(
        self,
        *,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        save_payment_method: bool,
        customer_ref: str | None,
        success_url: str,
        cancel_url: str,
        metadata: Mapping[str, Any] | None = None,
    ) -> dict[str, Any]: ...

    def retrieve_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> dict[str, Any]: ...

    def create_refund(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        reason: str,
    ) -> dict[str, Any]: ...

    def charge_payment_intent(
        self,
        *,
        order_id: str,
        payment_method_token: str,
        customer_ref: str | None,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        method: str,
        initiator: str,
    ) -> dict[str, Any]: ...


class HttpStripeGatewayClient:
    """HTTP client for Stripe REST API /v1 endpoints (or mock Stripe gateway server in tests)."""

    def __init__(self, config: StripeConfig, *, timeout_seconds: float = 10.0) -> None:
        self.config = config
        self.timeout_seconds = timeout_seconds

    def _request_json(
        self,
        method: str,
        path: str,
        *,
        form_data: Mapping[str, Any] | None = None,
        idempotency_key: str | None = None,
    ) -> dict[str, Any]:
        url = f"{self.config.base_url.rstrip('/')}/{path.lstrip('/')}"
        headers = {
            "Authorization": f"Bearer {self.config.secret_key}",
            "Accept": "application/json",
        }
        if idempotency_key:
            headers["Idempotency-Key"] = idempotency_key

        encoded: bytes | None = None
        if form_data is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded"
            encoded = urllib.parse.urlencode(
                [(str(k), str(v)) for k, v in form_data.items() if v is not None]
            ).encode("utf-8")

        req = urllib.request.Request(url, data=encoded, headers=headers, method=method.upper())
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_seconds) as resp:
                body = resp.read().decode("utf-8")
                return json.loads(body) if body else {}
        except urllib.error.HTTPError as exc:
            body_text = exc.read().decode("utf-8", errors="replace")
            if exc.code >= 500:
                raise StripeTransportError(f"Stripe HTTP {exc.code}: {body_text}") from exc
            try:
                return json.loads(body_text)
            except Exception as parse_exc:
                raise PaymentProviderError(f"Stripe HTTP {exc.code}: {body_text}") from parse_exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise StripeTransportError(f"Stripe transport/timeout failure: {exc}") from exc

    def create_checkout_session(
        self,
        *,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        save_payment_method: bool,
        customer_ref: str | None,
        success_url: str,
        cancel_url: str,
        metadata: Mapping[str, Any] | None = None,
    ) -> dict[str, Any]:
        form: dict[str, Any] = {
            "mode": "payment",
            "client_reference_id": order_id,
            "success_url": success_url,
            "cancel_url": cancel_url,
            "payment_method_types[0]": method,
            "line_items[0][quantity]": 1,
            "line_items[0][price_data][currency]": currency.lower(),
            "line_items[0][price_data][unit_amount]": amount_minor,
            "line_items[0][price_data][product_data][name]": f"Account Top-up ({order_id})",
            "metadata[order_id]": order_id,
            "payment_intent_data[metadata][order_id]": order_id,
        }
        if save_payment_method:
            form["payment_intent_data[setup_future_usage]"] = "off_session"
            form["metadata[save_payment_method]"] = "true"
        if customer_ref:
            form["metadata[customer_ref]"] = customer_ref
        for k, v in (metadata or {}).items():
            form[f"metadata[{k}]"] = str(v)

        return self._request_json(
            "POST",
            "/checkout/sessions",
            form_data=form,
            idempotency_key=f"checkout:{order_id}",
        )

    def retrieve_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> dict[str, Any]:
        if gateway_transaction_id:
            return self._request_json(
                "GET",
                f"/payment_intents/{urllib.parse.quote(gateway_transaction_id, safe='')}",
            )
        query = urllib.parse.urlencode({"order_id": order_id})
        return self._request_json("GET", f"/payment_intents/search?{query}")

    def create_refund(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        reason: str,
    ) -> dict[str, Any]:
        return self._request_json(
            "POST",
            "/refunds",
            form_data={
                "payment_intent": gateway_transaction_id,
                "amount": amount_minor,
                "metadata[order_id]": order_id,
                "metadata[currency]": currency.upper(),
                "reason": "requested_by_customer",
            },
            idempotency_key=idempotency_key,
        )

    def charge_payment_intent(
        self,
        *,
        order_id: str,
        payment_method_token: str,
        customer_ref: str | None,
        amount_minor: int,
        currency: str,
        idempotency_key: str,
        method: str,
        initiator: str,
    ) -> dict[str, Any]:
        form: dict[str, Any] = {
            "amount": amount_minor,
            "currency": currency.lower(),
            "payment_method": payment_method_token,
            "confirm": "true",
            "off_session": "true" if initiator == "merchant" else "false",
            "payment_method_types[0]": method,
            "metadata[order_id]": order_id,
        }
        if customer_ref:
            form["customer"] = customer_ref
        return self._request_json(
            "POST",
            "/payment_intents",
            form_data=form,
            idempotency_key=idempotency_key,
        )
