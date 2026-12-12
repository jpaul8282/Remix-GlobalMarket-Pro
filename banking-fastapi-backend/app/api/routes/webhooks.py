from __future__ import annotations

import json
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.providers.base import ProviderValidationError, SignatureVerificationError
from app.services.webhook_service import GlobalPaymentsWebhookService, WebhookForbiddenError

router = APIRouter(tags=["globalpayments-webhooks"])


def get_gp_webhook_service(request: Request) -> GlobalPaymentsWebhookService:
    svc = getattr(request.app.state, "webhook_service", None) or getattr(
        request.app.state, "gp_webhook_service", None
    )
    if svc is None:
        raise HTTPException(status_code=500, detail="WebhookService not configured")
    return svc


async def _extract_payload(request: Request) -> tuple[dict[str, Any], bytes]:
    raw_body = await request.body()
    content_type = request.headers.get("content-type", "").lower()
    if "application/json" in content_type:
        data = json.loads(raw_body.decode("utf-8")) if raw_body else {}
        return dict(data), raw_body
    form = await request.form()
    return {str(k): str(v) for k, v in form.items()}, raw_body


def _resolve_client_ip(request: Request) -> str | None:
    forwarded = request.headers.get("x-forwarded-for")
    if forwarded:
        return forwarded.split(",")[0].strip()
    return request.client.host if request.client else None


@router.post("/webhooks/globalpayments")
async def globalpayments_status_update(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Authoritative Status Update URL endpoint (POST /webhooks/globalpayments)."""
    payload, raw_body = await _extract_payload(request)
    try:
        outcome = service.process_status_update(
            payload=payload,
            headers=dict(request.headers),
            raw_body=raw_body,
            client_ip=_resolve_client_ip(request),
        )
    except WebhookForbiddenError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc
    except SignatureVerificationError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=str(exc)) from exc
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "received": True,
        "status": outcome.status,
        "order_id": outcome.order_id,
    }


@router.post("/payments/globalpayments/response")
async def globalpayments_customer_response_post(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Customer browser response URL: verifies signature and returns UI state ONLY (never credits)."""
    payload, _ = await _extract_payload(request)
    try:
        outcome = service.process_customer_return(
            payload=payload,
            headers=dict(request.headers),
            client_ip=_resolve_client_ip(request),
        )
    except SignatureVerificationError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=str(exc)) from exc

    return {
        "ui_state": outcome.ui_state,
        "order_id": outcome.order_id,
        "gateway_transaction_id": outcome.gateway_transaction_id,
        "message": outcome.message,
    }


@router.get("/payments/globalpayments/response")
async def globalpayments_customer_response_get(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Customer browser GET response fallback: verifies signature and returns UI state ONLY."""
    payload = {str(k): str(v) for k, v in request.query_params.items()}
    try:
        outcome = service.process_customer_return(
            payload=payload,
            headers=dict(request.headers),
            client_ip=_resolve_client_ip(request),
        )
    except SignatureVerificationError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=str(exc)) from exc

    return {
        "ui_state": outcome.ui_state,
        "order_id": outcome.order_id,
        "gateway_transaction_id": outcome.gateway_transaction_id,
        "message": outcome.message,
    }


@router.post("/webhooks/stripe")
async def stripe_webhook(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Authoritative Stripe webhook endpoint sharing the same verified ledger contract."""
    return await globalpayments_status_update(request=request, service=service)


@router.get("/payments/stripe/response")
async def stripe_customer_response_get(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Stripe customer return URL: verifies signature and returns UI state ONLY (never credits)."""
    return await globalpayments_customer_response_get(request=request, service=service)


@router.post("/payments/stripe/response")
async def stripe_customer_response_post(
    request: Request,
    service: GlobalPaymentsWebhookService = Depends(get_gp_webhook_service),
) -> dict[str, Any]:
    """Stripe customer POST return URL: verifies signature and returns UI state ONLY."""
    return await globalpayments_customer_response_post(request=request, service=service)
