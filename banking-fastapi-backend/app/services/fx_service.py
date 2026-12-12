from __future__ import annotations

from dataclasses import replace
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
from typing import Any, Mapping

from app.core.config import Settings
from app.core.security import InMemoryRateLimiter, enforce_step_up_2fa
from app.providers.base import ProviderValidationError
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.storage.fx_repository import (
    FxQuoteRecord,
    FxRepository,
    TransferIdempotencyConflictError,
    TransferRecord,
)
from app.storage.repository import BankingRepository


class FxQuoteExpiredError(ProviderValidationError):
    """Raised when attempting to execute a cross-currency transfer after the 30s quote TTL."""


class SilentConversionError(ProviderValidationError):
    """Raised when a cross-currency transfer is attempted without an explicit FX quote."""


DEFAULT_USD_MID_RATES: dict[str, Decimal] = {
    "USD": Decimal("1.0"),
    "EUR": Decimal("0.92"),
    "GBP": Decimal("0.79"),
    "CHF": Decimal("0.88"),
    "JPY": Decimal("150.00"),
    "KRW": Decimal("1380.00"),
    "VND": Decimal("25400.00"),
    "KWD": Decimal("0.307"),
    "BHD": Decimal("0.376"),
    "OMR": Decimal("0.385"),
    "JOD": Decimal("0.709"),
}


class FxRateProvider:
    """Mid-market FX rate lookup with configurable margin bps."""

    def __init__(
        self,
        *,
        usd_rates: Mapping[str, Decimal] | None = None,
        default_margin_bps: int = 50,
    ) -> None:
        self.usd_rates: dict[str, Decimal] = dict(usd_rates or DEFAULT_USD_MID_RATES)
        self.default_margin_bps = default_margin_bps

    def get_mid_rate(self, source_currency: str, target_currency: str) -> Decimal:
        src = source_currency.strip().upper()
        dst = target_currency.strip().upper()
        if src not in self.usd_rates or dst not in self.usd_rates:
            raise ProviderValidationError(f"Unsupported FX pair: {src}/{dst}")
        if src == dst:
            return Decimal("1.0")
        # USD per 1 unit of src -> dst per 1 unit of src
        return (self.usd_rates[dst] / self.usd_rates[src]).quantize(Decimal("0.00000001"), rounding=ROUND_HALF_UP)


class FxConversionService:
    """Explicit FX quoting (30s TTL) and multi-currency account transfer service (no silent conversion)."""

    QUOTE_TTL_SECONDS = 30

    def __init__(
        self,
        *,
        banking_repository: BankingRepository,
        fx_repository: FxRepository,
        settings: Settings,
        rate_provider: FxRateProvider | None = None,
        rate_limiter: InMemoryRateLimiter | None = None,
        compliance_service: Any = None,
    ) -> None:
        self.banking_repository = banking_repository
        self.fx_repository = fx_repository
        self.settings = settings
        self.rate_provider = rate_provider or FxRateProvider()
        self.rate_limiter = rate_limiter or InMemoryRateLimiter(max_requests=20, window_seconds=60)
        self.compliance_service = compliance_service

    def _convert_minor_units(
        self,
        *,
        source_amount_minor: int,
        source_currency: str,
        target_currency: str,
        effective_rate: Decimal,
    ) -> int:
        decimals = self.settings.globalpayments.minor_unit_decimals
        if source_currency not in decimals or target_currency not in decimals:
            raise ProviderValidationError(
                f"Currency decimal metadata missing for {source_currency} or {target_currency}"
            )
        src_dec = decimals[source_currency]
        dst_dec = decimals[target_currency]
        src_major = Decimal(source_amount_minor) / (Decimal(10) ** src_dec)
        dst_major = src_major * effective_rate
        dst_minor = int((dst_major * (Decimal(10) ** dst_dec)).quantize(Decimal("1"), rounding=ROUND_HALF_UP))
        if dst_minor <= 0:
            raise ProviderValidationError("Converted target amount is too small (< 1 minor unit)")
        return dst_minor

    def create_quote(
        self,
        *,
        user_id: str,
        source_currency: str,
        target_currency: str,
        source_amount_minor: int,
        margin_bps: int | None = None,
        now: datetime | None = None,
    ) -> FxQuoteRecord:
        self.rate_limiter.check(f"fx_quote:{user_id}")
        if source_amount_minor <= 0:
            raise ProviderValidationError("source_amount_minor must be positive")

        src = source_currency.strip().upper()
        dst = target_currency.strip().upper()
        if src == dst:
            raise ProviderValidationError("FX quote requires distinct source and target currencies")

        decimals = self.settings.globalpayments.minor_unit_decimals
        if src not in decimals or dst not in decimals:
            raise ProviderValidationError(f"Unsupported currency in decimal table: {src}/{dst}")

        applied_margin = self.rate_provider.default_margin_bps if margin_bps is None else margin_bps
        if applied_margin < 0:
            raise ProviderValidationError("margin_bps cannot be negative")

        mid_rate = self.rate_provider.get_mid_rate(src, dst)
        margin_factor = Decimal("1") - (Decimal(applied_margin) / Decimal("10000"))
        effective_rate = (mid_rate * margin_factor).quantize(Decimal("0.00000001"), rounding=ROUND_HALF_UP)

        target_amount_minor = self._convert_minor_units(
            source_amount_minor=source_amount_minor,
            source_currency=src,
            target_currency=dst,
            effective_rate=effective_rate,
        )

        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        expires_at = current + timedelta(seconds=self.QUOTE_TTL_SECONDS)

        return self.fx_repository.create_quote(
            user_id=user_id,
            source_currency=src,
            target_currency=dst,
            source_amount_minor=source_amount_minor,
            target_amount_minor=target_amount_minor,
            mid_rate=str(mid_rate),
            margin_bps=applied_margin,
            effective_rate=str(effective_rate),
            expires_at=expires_at,
            created_at=current,
        )

    def get_quote_for_user(
        self,
        *,
        user_id: str,
        quote_id: str,
        now: datetime | None = None,
    ) -> FxQuoteRecord:
        q = self.fx_repository.get_quote(quote_id)
        if q is None:
            raise KeyError(f"FX quote not found: {quote_id}")
        if q.user_id != user_id:
            raise PermissionError("FX quote does not belong to user")
        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        if q.status == "quoted" and current > q.expires_at.astimezone(timezone.utc):
            return replace(q, status="expired")
        return q

    def execute_transfer(
        self,
        *,
        user_id: str,
        source_account_id: str,
        target_account_id: str | None = None,
        to_iban: str | None = None,
        source_amount_minor: int,
        currency: str | None = None,
        idempotency_key: str,
        fx_quote_id: str | None = None,
        step_up_verified: bool = False,
        now: datetime | None = None,
    ) -> TransferRecord:
        clean_idem = (idempotency_key or "").strip()
        if not clean_idem:
            raise IdempotencyMissingError("Idempotency-Key header is required")
        if source_amount_minor <= 0:
            raise ProviderValidationError("source_amount_minor must be positive")

        self.rate_limiter.check(f"transfer:{user_id}")

        src_acct = self.banking_repository.get_account(source_account_id)
        if src_acct is None:
            raise ProviderValidationError("Source or target account not found")
        if target_account_id:
            dst_acct = self.banking_repository.get_account(target_account_id)
        elif to_iban:
            dst_acct = self.banking_repository.get_account_by_iban(to_iban)
        else:
            raise ProviderValidationError("target_account_id or to_iban is required")
        if dst_acct is None:
            raise ProviderValidationError("Source or target account not found")
        if src_acct.user_id != user_id:
            raise ProviderValidationError("Source account does not belong to user")
        if currency and src_acct.currency != currency.strip().upper():
            raise ProviderValidationError(
                f"Source account currency {src_acct.currency} does not match requested currency {currency}"
            )

        enforce_step_up_2fa(
            amount_minor=source_amount_minor,
            currency=src_acct.currency,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
            threshold_eur_minor=self.settings.step_up_2fa_threshold_eur_minor,
            step_up_verified=step_up_verified,
        )

        if src_acct.currency != dst_acct.currency and not fx_quote_id:
            raise SilentConversionError(
                f"Explicit fx_quote_id is required to transfer between {src_acct.currency} and {dst_acct.currency}"
            )

        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        try:
            transfer = self.fx_repository.execute_transfer(
                user_id=user_id,
                source_account_id=source_account_id,
                target_account_id=dst_acct.id,
                source_amount_minor=source_amount_minor,
                quote_id=fx_quote_id,
                idempotency_key=f"{user_id}:{clean_idem}",
                now=current,
            )
            if self.compliance_service is not None:
                self.compliance_service.evaluate_transfer(transfer, now=current)
            return transfer
        except TransferIdempotencyConflictError as exc:
            raise IdempotencyConflictError(str(exc)) from exc
        except TimeoutError as exc:
            raise FxQuoteExpiredError(str(exc)) from exc
        except (ValueError, KeyError, PermissionError) as exc:
            raise ProviderValidationError(str(exc)) from exc
