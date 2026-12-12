from __future__ import annotations

import hashlib
import json
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any

from app.core.config import Settings
from app.core.redaction import redact_payload
from app.core.security import InMemoryRateLimiter, enforce_step_up_2fa
from app.providers.base import PaymentProvider, ProviderValidationError
from app.storage.repository import BankingRepository


class IdempotencyMissingError(ProviderValidationError):
    """Raised when required Idempotency-Key header is absent."""


class IdempotencyConflictError(Exception):
    """Raised when an Idempotency-Key is reused with a different request payload."""


class AccountUnavailableError(ProviderValidationError):
    """Raised when target currency account does not exist or is frozen/closed."""


@dataclass(frozen=True)
class TopupCheckoutResponse:
    order_id: str
    status: str
    url: str
    form_fields: dict[str, str]
    integration_style: str
    client_token: str | None = None

    def to_dict(self) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "order_id": self.order_id,
            "status": self.status,
            "url": self.url,
            "form_fields": self.form_fields,
            "integration_style": self.integration_style,
        }
        if self.client_token is not None:
            payload["client_token"] = self.client_token
        return payload


class TopupCheckoutService:
    """Handles POST /topups/checkout with idempotency, rate limiting, step-up 2FA, and signed provider sessions."""

    def __init__(
        self,
        *,
        provider: PaymentProvider,
        repository: BankingRepository,
        settings: Settings,
        rate_limiter: InMemoryRateLimiter | None = None,
    ) -> None:
        self.provider = provider
        self.repository = repository
        self.settings = settings
        self.rate_limiter = rate_limiter or InMemoryRateLimiter(max_requests=20, window_seconds=60)

    def initiate_checkout(
        self,
        *,
        user_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        idempotency_key: str,
        save_payment_method: bool = False,
        step_up_verified: bool = False,
        lang: str = "EN",
        client_ip: str | None = None,
    ) -> TopupCheckoutResponse:
        clean_idem = (idempotency_key or "").strip()
        if not clean_idem:
            raise IdempotencyMissingError("Idempotency-Key header is required")

        self.rate_limiter.check(f"topup:{user_id}")

        norm_currency = currency.strip().upper()
        norm_method = method.strip().lower()
        canonical_req = json.dumps(
            {
                "user_id": user_id,
                "amount_minor": amount_minor,
                "currency": norm_currency,
                "method": norm_method,
                "save_payment_method": save_payment_method,
            },
            sort_keys=True,
        )
        req_hash = hashlib.sha256(canonical_req.encode("utf-8")).hexdigest()
        scoped_key = f"{user_id}:{clean_idem}"

        existing_idem = self.repository.get_idempotency_record("topups:checkout", scoped_key)
        if existing_idem is not None:
            if existing_idem.request_hash != req_hash:
                raise IdempotencyConflictError(
                    "Idempotency-Key already used with different top-up parameters"
                )
            cached = existing_idem.response_json
            return TopupCheckoutResponse(
                order_id=str(cached["order_id"]),
                status=str(cached["status"]),
                url=str(cached["url"]),
                form_fields=dict(cached["form_fields"]),
                integration_style=str(cached.get("integration_style", "hpp")),
                client_token=cached.get("client_token"),
            )

        enforce_step_up_2fa(
            amount_minor=amount_minor,
            currency=norm_currency,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
            threshold_eur_minor=self.settings.step_up_2fa_threshold_eur_minor,
            step_up_verified=step_up_verified,
        )

        account = self.repository.get_account_for_user(user_id, norm_currency)
        if account is None:
            raise AccountUnavailableError(f"No {norm_currency} account found for user")
        if account.status != "active":
            raise AccountUnavailableError(f"Target {norm_currency} account is {account.status}")

        ts_prefix = datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S")
        order_id = f"TOPUP-{ts_prefix}-{uuid.uuid4().hex[:8].upper()}"

        session = self.provider.create_topup_checkout(
            order_id=order_id,
            amount_minor=amount_minor,
            currency=norm_currency,
            method=norm_method,
            save_payment_method=save_payment_method,
            customer_ref=f"payer_{user_id}" if save_payment_method else None,
            metadata={"lang": lang},
        )

        self.repository.create_pending_payment(
            account_id=account.id,
            user_id=user_id,
            provider=self.provider.name,
            order_id=order_id,
            amount_minor=amount_minor,
            currency=norm_currency,
            method=norm_method,
            idempotency_key=scoped_key,
            integration_style=session.integration_style,
        )

        response = TopupCheckoutResponse(
            order_id=order_id,
            status="pending",
            url=session.url,
            form_fields=session.form_fields,
            integration_style=session.integration_style,
            client_token=session.client_token,
        )
        self.repository.save_idempotency_record(
            "topups:checkout",
            scoped_key,
            req_hash,
            response.to_dict(),
        )
        self.repository.write_audit_log(
            actor_id=user_id,
            action="payment.checkout_initiated",
            entity_type="payment",
            entity_id=order_id,
            ip_address=client_ip,
            details_redacted=redact_payload(
                {
                    "provider": self.provider.name,
                    "amount_minor": amount_minor,
                    "currency": norm_currency,
                    "method": norm_method,
                    "integration_style": session.integration_style,
                    **session.form_fields,
                }
            ),
        )
        return response
