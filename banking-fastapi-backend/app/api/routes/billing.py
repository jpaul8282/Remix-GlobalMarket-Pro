from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel, Field

from app.api.dependencies import get_current_principal, require_admin_actor
from app.core.jwt_auth import SupabasePrincipal
from app.providers.base import ProviderValidationError
from app.services.billing_service import BillingEngineService

router = APIRouter(tags=["billing"])


class CancelSubscriptionRequest(BaseModel):
    subscription_id: str | None = None
    immediate: bool = Field(default=False)


class RetokenizePaymentMethodRequest(BaseModel):
    currency: str = Field(..., min_length=3, max_length=3)
    method: str = Field(default="card", min_length=2, max_length=32)
    consent_given: bool = Field(..., description="Must be explicitly true to store tokenized card credentials")


class SubscribePlanRequest(BaseModel):
    plan_code: str = Field(..., min_length=2, max_length=64)
    currency: str = Field(..., min_length=3, max_length=3)
    method: str = Field(default="card", min_length=2, max_length=32)
    consent_given: bool = Field(..., description="Explicit consent for stored-credential billing")


def get_billing_service(request: Request) -> BillingEngineService:
    svc = getattr(request.app.state, "billing_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="BillingEngineService not configured")
    return svc


@router.get("/billing/plans")
async def list_billing_plans(
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Return active subscription plans and per-currency minor-unit pricing with VAT bps."""
    return {"plans": service.list_plans()}


@router.post("/billing/subscribe")
async def subscribe_plan(
    body: SubscribePlanRequest,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Initiate a customer-initiated subscription checkout with explicit recurring consent."""
    try:
        return service.start_subscription_checkout(
            user_id=principal.user_id,
            plan_code=body.plan_code,
            currency=body.currency,
            method=body.method,
            consent_given=body.consent_given,
        )
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc


@router.get("/billing")
async def get_billing_overview(
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Return customer subscription, tokenized payment methods (no PAN), and invoices."""
    return service.get_billing_summary(principal.user_id)


@router.post("/subscriptions/cancel")
async def cancel_subscription(
    body: CancelSubscriptionRequest,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    try:
        sub = service.cancel_subscription(
            user_id=principal.user_id,
            subscription_id=body.subscription_id,
            immediate=body.immediate,
        )
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc

    return {
        "subscription_id": sub.id,
        "status": sub.status,
        "cancel_at_period_end": sub.cancel_at_period_end,
        "current_period_end": sub.current_period_end.isoformat(),
    }


@router.post("/billing/payment-method")
async def start_retokenize_payment_method(
    body: RetokenizePaymentMethodRequest,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Start a customer-initiated HPP/hosted-fields flow to save/replace the stored payment token."""
    try:
        session = service.start_retokenize_checkout(
            user_id=principal.user_id,
            currency=body.currency,
            method=body.method,
            consent_given=body.consent_given,
        )
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "order_id": session.order_id,
        "url": session.url,
        "form_fields": session.form_fields,
        "integration_style": session.integration_style,
        "client_token": session.client_token,
    }


@router.delete("/billing/payment-method/{payment_method_id}")
async def revoke_payment_method(
    payment_method_id: str,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Revoke an owned stored payment method token."""
    try:
        pm = service.revoke_payment_method(
            user_id=principal.user_id,
            payment_method_id=payment_method_id,
        )
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc

    return {
        "id": pm.id,
        "status": pm.status,
        "is_default": pm.is_default,
    }


@router.post("/billing/authenticate/{auth_token}")
async def start_3ds_authentication(
    auth_token: str,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    """Start a customer-initiated (CIT) 3DS flow for a renewal invoice in requires_action."""
    try:
        session = service.start_3ds_authentication(user_id=principal.user_id, auth_token=auth_token)
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "order_id": session.order_id,
        "url": session.url,
        "form_fields": session.form_fields,
        "integration_style": session.integration_style,
        "client_token": session.client_token,
    }


@router.get("/invoices")
async def list_invoices(
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, Any]:
    summary = service.get_billing_summary(principal.user_id)
    return {"invoices": summary["invoices"]}


@router.get("/invoices/{invoice_id}/pdf")
async def download_invoice_pdf(
    invoice_id: str,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: BillingEngineService = Depends(get_billing_service),
) -> Response:
    """Download an app-generated VAT invoice PDF."""
    try:
        invoice, pdf_bytes = service.get_invoice_pdf_bytes(
            user_id=principal.user_id,
            invoice_id=invoice_id,
            customer_email=principal.email,
        )
    except ProviderValidationError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc

    return Response(
        content=pdf_bytes,
        media_type="application/pdf",
        headers={"Content-Disposition": f'attachment; filename="{invoice.invoice_number}.pdf"'},
    )


@router.post("/admin/billing/run-daily")
async def trigger_daily_billing(
    _: str = Depends(require_admin_actor),
    service: BillingEngineService = Depends(get_billing_service),
) -> dict[str, int]:
    summary = service.run_daily_billing()
    return summary.__dict__
