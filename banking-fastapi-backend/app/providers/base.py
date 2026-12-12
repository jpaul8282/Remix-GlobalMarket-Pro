from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from typing import Any, Mapping


class PaymentProviderError(Exception):
    """Base error raised by PaymentProvider implementations."""


class SignatureVerificationError(PaymentProviderError):
    """Raised when webhook/callback signature or timestamp validation fails."""


class ProviderValidationError(PaymentProviderError):
    """Raised when amount, currency, or payment method rules are violated."""


@dataclass(frozen=True)
class CheckoutSessionResult:
    provider: str
    order_id: str
    url: str
    form_fields: dict[str, str] = field(default_factory=dict)
    client_token: str | None = None
    integration_style: str = "hpp"


@dataclass(frozen=True)
class CanonicalWebhookEvent:
    provider: str
    channel: str  # "status_update" | "customer_return"
    event_key: str
    event_type: str
    order_id: str
    gateway_transaction_id: str
    result_status: str  # "success" | "failed" | "pending" | "requires_action" | "disputed"
    result_code: str
    message: str
    amount_minor: int | None
    currency: str | None
    timestamp: str
    auth_code: str = ""
    saved_payment_method: dict[str, Any] | None = None
    action_url: str | None = None


@dataclass(frozen=True)
class GatewayTransactionStatus:
    provider: str
    order_id: str
    gateway_transaction_id: str
    status: str  # "pending" | "succeeded" | "failed" | "requires_action" | "refunded" | "disputed"
    amount_minor: int | None = None
    currency: str | None = None
    raw_code: str = ""
    message: str = ""


@dataclass(frozen=True)
class RefundResult:
    provider: str
    order_id: str
    gateway_refund_id: str
    status: str  # "succeeded" | "pending" | "failed"
    amount_minor: int
    currency: str
    message: str = ""


@dataclass(frozen=True)
class StoredChargeResult:
    provider: str
    order_id: str
    gateway_transaction_id: str
    status: str  # "succeeded" | "failed" | "requires_action"
    amount_minor: int
    currency: str
    failure_code: str | None = None
    failure_message: str | None = None
    requires_action_url: str | None = None


class PaymentProvider(ABC):
    """Drop-in payment provider interface implemented by StripeProvider and GlobalPaymentsProvider."""

    name: str

    @abstractmethod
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
        """Create a checkout session (HPP redirect form or Stripe Checkout session)."""

    @abstractmethod
    def verify_webhook(
        self,
        *,
        payload: Mapping[str, Any] | bytes | str,
        headers: Mapping[str, str],
        raw_body: bytes | None = None,
    ) -> CanonicalWebhookEvent:
        """Verify an asynchronous server-to-server webhook / status update."""

    @abstractmethod
    def verify_customer_response(
        self,
        *,
        payload: Mapping[str, Any],
        headers: Mapping[str, str] | None = None,
    ) -> CanonicalWebhookEvent:
        """Verify customer browser return parameters (UI state only; never credits ledger)."""

    @abstractmethod
    def get_transaction_status(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str | None = None,
    ) -> GatewayTransactionStatus:
        """Query the gateway for the latest transaction status during reconciliation."""

    @abstractmethod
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
        """Issue a full or partial refund through the payment gateway."""

    @abstractmethod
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
        """Charge a previously stored payment token (MIT recurring or CIT step-up)."""
