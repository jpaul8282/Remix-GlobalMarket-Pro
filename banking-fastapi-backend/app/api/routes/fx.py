from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from pydantic import BaseModel, Field

from app.api.dependencies import get_current_principal
from app.core.jwt_auth import SupabasePrincipal
from app.core.security import RateLimitExceededError, StepUpRequiredError
from app.providers.base import ProviderValidationError
from app.services.fx_service import FxConversionService, FxQuoteExpiredError, SilentConversionError
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError

router = APIRouter(tags=["multi-currency-fx"])


class CreateFxQuoteRequest(BaseModel):
    source_currency: str = Field(..., min_length=3, max_length=3)
    target_currency: str = Field(..., min_length=3, max_length=3)
    source_amount_minor: int = Field(..., gt=0)


class ExecuteTransferRequest(BaseModel):
    source_account_id: str | None = None
    from_account_id: str | None = None
    target_account_id: str | None = None
    to_iban: str | None = None
    source_amount_minor: int | None = Field(default=None, gt=0)
    amount_minor: int | None = Field(default=None, gt=0)
    currency: str | None = Field(default=None, min_length=3, max_length=3)
    fx_quote_id: str | None = None


def get_fx_service(request: Request) -> FxConversionService:
    svc = getattr(request.app.state, "fx_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="FxConversionService not configured")
    return svc


@router.get("/currencies")
async def get_currency_rules(request: Request) -> dict[str, Any]:
    gp = request.app.state.settings.globalpayments
    return {
        "minor_unit_decimals": gp.minor_unit_decimals,
        "currencies": {
            code: {
                "min_amount_minor": rule.min_amount_minor,
                "max_amount_minor": rule.max_amount_minor,
                "enabled_methods": list(rule.enabled_methods),
                "recurring_methods": list(rule.recurring_methods),
            }
            for code, rule in gp.currency_rules.items()
        },
    }


@router.post("/fx/quotes")
async def create_fx_quote(
    body: CreateFxQuoteRequest,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: FxConversionService = Depends(get_fx_service),
) -> dict[str, Any]:
    """Create an explicit 30-second FX quote with rate and margin bps."""
    try:
        q = service.create_quote(
            user_id=principal.user_id,
            source_currency=body.source_currency,
            target_currency=body.target_currency,
            source_amount_minor=body.source_amount_minor,
        )
    except RateLimitExceededError as exc:
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail=str(exc)) from exc
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "quote_id": q.id,
        "source_currency": q.source_currency,
        "target_currency": q.target_currency,
        "source_amount_minor": q.source_amount_minor,
        "target_amount_minor": q.target_amount_minor,
        "mid_rate": q.mid_rate,
        "margin_bps": q.margin_bps,
        "effective_rate": q.effective_rate,
        "expires_at": q.expires_at.isoformat(),
        "status": q.status,
    }


@router.get("/fx/quotes/{quote_id}")
async def get_fx_quote(
    quote_id: str,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: FxConversionService = Depends(get_fx_service),
) -> dict[str, Any]:
    """Fetch an owned FX quote with current 30-second TTL validity status."""
    try:
        q = service.get_quote_for_user(user_id=principal.user_id, quote_id=quote_id)
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except PermissionError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc

    return {
        "quote_id": q.id,
        "source_currency": q.source_currency,
        "target_currency": q.target_currency,
        "source_amount_minor": q.source_amount_minor,
        "target_amount_minor": q.target_amount_minor,
        "mid_rate": q.mid_rate,
        "margin_bps": q.margin_bps,
        "effective_rate": q.effective_rate,
        "expires_at": q.expires_at.isoformat(),
        "status": q.status,
    }


@router.post("/transfers")
async def create_transfer(
    body: ExecuteTransferRequest,
    idempotency_key: str | None = Header(default=None, alias="Idempotency-Key"),
    x_step_up_verified: str | None = Header(default=None, alias="X-Step-Up-Verified"),
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: FxConversionService = Depends(get_fx_service),
) -> dict[str, Any]:
    """Execute an atomic transfer; cross-currency transfers require a non-expired explicit FX quote."""
    step_up_ok = principal.is_step_up_aal2 or (x_step_up_verified or "").strip().lower() == "true"
    src_id = body.source_account_id or body.from_account_id
    amt = body.source_amount_minor if body.source_amount_minor is not None else body.amount_minor
    if not src_id or amt is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="source_account_id/from_account_id and source_amount_minor/amount_minor are required",
        )
    try:
        tr = service.execute_transfer(
            user_id=principal.user_id,
            source_account_id=src_id,
            target_account_id=body.target_account_id,
            to_iban=body.to_iban,
            source_amount_minor=amt,
            currency=body.currency,
            idempotency_key=idempotency_key or "",
            fx_quote_id=body.fx_quote_id,
            step_up_verified=step_up_ok,
        )
    except RateLimitExceededError as exc:
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail=str(exc)) from exc
    except StepUpRequiredError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc
    except IdempotencyConflictError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except (FxQuoteExpiredError, SilentConversionError, IdempotencyMissingError, ProviderValidationError) as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "transfer_id": tr.id,
        "source_currency": tr.source_currency,
        "target_currency": tr.target_currency,
        "source_amount_minor": tr.source_amount_minor,
        "target_amount_minor": tr.target_amount_minor,
        "fx_quote_id": tr.fx_quote_id,
        "fx_rate": tr.fx_rate,
        "fx_margin_bps": tr.fx_margin_bps,
        "quote_expires_at": tr.quote_expires_at.isoformat() if tr.quote_expires_at else None,
        "status": tr.status,
    }
