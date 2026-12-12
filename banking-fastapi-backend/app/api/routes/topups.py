from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from pydantic import BaseModel, Field

from app.api.dependencies import get_current_principal
from app.core.jwt_auth import SupabasePrincipal
from app.core.security import RateLimitExceededError, StepUpRequiredError
from app.providers.base import ProviderValidationError
from app.services.topup_service import IdempotencyConflictError, TopupCheckoutService

router = APIRouter(tags=["topups"])


class TopupCheckoutRequest(BaseModel):
    amount_minor: int = Field(..., gt=0, description="Amount in integer minor units (cents)")
    currency: str = Field(..., min_length=3, max_length=3)
    method: str = Field(..., min_length=2, max_length=32)
    save_payment_method: bool = Field(default=False)
    lang: str = Field(default="EN", min_length=2, max_length=5)


def get_topup_service(request: Request) -> TopupCheckoutService:
    svc = getattr(request.app.state, "topup_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="TopupCheckoutService not configured")
    return svc


@router.post("/topups/checkout")
async def create_topup_checkout(
    body: TopupCheckoutRequest,
    request: Request,
    idempotency_key: str | None = Header(default=None, alias="Idempotency-Key"),
    x_step_up_verified: str | None = Header(default=None, alias="X-Step-Up-Verified"),
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: TopupCheckoutService = Depends(get_topup_service),
) -> dict[str, Any]:
    """Create a pending top-up and return {url, form_fields} for HPP auto-submit POST."""
    client_ip = request.client.host if request.client else None
    step_up_ok = principal.is_step_up_aal2 or (x_step_up_verified or "").strip().lower() == "true"
    try:
        result = service.initiate_checkout(
            user_id=principal.user_id,
            amount_minor=body.amount_minor,
            currency=body.currency,
            method=body.method,
            idempotency_key=idempotency_key or "",
            save_payment_method=body.save_payment_method,
            step_up_verified=step_up_ok,
            lang=body.lang,
            client_ip=client_ip,
        )
    except RateLimitExceededError as exc:
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail=str(exc)) from exc
    except StepUpRequiredError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc
    except IdempotencyConflictError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return result.to_dict()
