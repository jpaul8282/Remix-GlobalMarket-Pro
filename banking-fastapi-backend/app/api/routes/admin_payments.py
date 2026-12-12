from __future__ import annotations

import json
from typing import Any, Literal

from fastapi import APIRouter, Depends, Header, HTTPException, Query, Request, status
from pydantic import BaseModel, Field

from app.api.dependencies import require_admin_actor, require_compliance_reader
from app.core.jwt_auth import SupabasePrincipal
from app.providers.base import PaymentProviderError, ProviderValidationError
from app.services.compliance_service import ComplianceMonitoringService
from app.services.reconciliation_service import ReconciliationService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.repository import BankingRepository

router = APIRouter(tags=["admin-payments"])


class RefundRequest(BaseModel):
    amount_minor: int | None = Field(default=None, gt=0, description="Partial refund minor units; omit for full")
    reason: str = Field(default="requested_by_admin", min_length=2, max_length=200)


class ManualDisputeRequest(BaseModel):
    amount_minor: int | None = Field(default=None, gt=0)
    reason: str = Field(..., min_length=2, max_length=300)
    gateway_dispute_id: str | None = Field(default=None, max_length=120)


class ResolveDisputeRequest(BaseModel):
    outcome: Literal["won", "lost"]


class ResolveFlaggedTransactionRequest(BaseModel):
    status: Literal["reviewed", "cleared", "escalated"]
    resolution_note: str = Field(default="", max_length=500)


def get_refund_dispute_service(request: Request) -> RefundAndDisputeService:
    svc = getattr(request.app.state, "refund_dispute_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="RefundAndDisputeService not configured")
    return svc


def get_reconciliation_service(request: Request) -> ReconciliationService:
    svc = getattr(request.app.state, "reconciliation_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="ReconciliationService not configured")
    return svc


def get_compliance_service(request: Request) -> ComplianceMonitoringService:
    svc = getattr(request.app.state, "compliance_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="ComplianceMonitoringService not configured")
    return svc


def get_webhook_service(request: Request) -> GlobalPaymentsWebhookService:
    svc = getattr(request.app.state, "webhook_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="WebhookService not configured")
    return svc


def get_banking_repository(request: Request) -> BankingRepository:
    repo = getattr(request.app.state, "repository", None)
    if repo is None:
        raise HTTPException(status_code=500, detail="BankingRepository not configured")
    return repo


@router.post("/payments/{payment_id}/refund")
async def refund_payment(
    payment_id: str,
    body: RefundRequest,
    idempotency_key: str | None = Header(default=None, alias="Idempotency-Key"),
    actor_id: str = Depends(require_admin_actor),
    service: RefundAndDisputeService = Depends(get_refund_dispute_service),
) -> dict[str, Any]:
    """Admin endpoint for idempotent full or partial payment refunds."""
    try:
        rec = service.refund_payment(
            payment_id=payment_id,
            amount_minor=body.amount_minor,
            reason=body.reason,
            idempotency_key=idempotency_key or "",
            actor_id=actor_id,
        )
    except IdempotencyMissingError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    except IdempotencyConflictError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except (ProviderValidationError, ValueError) as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except PaymentProviderError as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)) from exc

    return {
        "refund_id": rec.id,
        "payment_id": rec.payment_id,
        "order_id": rec.order_id,
        "gateway_refund_id": rec.gateway_refund_id,
        "amount_minor": rec.amount_minor,
        "currency": rec.currency,
        "reason": rec.reason,
        "status": rec.status,
    }


@router.post("/payments/{payment_id}/dispute")
async def open_manual_dispute(
    payment_id: str,
    body: ManualDisputeRequest,
    actor_id: str = Depends(require_admin_actor),
    service: RefundAndDisputeService = Depends(get_refund_dispute_service),
) -> dict[str, Any]:
    """Admin fallback to log a chargeback/dispute and freeze disputed funds."""
    try:
        disp = service.open_manual_dispute(
            payment_id=payment_id,
            amount_minor=body.amount_minor,
            reason=body.reason,
            actor_id=actor_id,
            gateway_dispute_id=body.gateway_dispute_id,
        )
    except (ProviderValidationError, ValueError) as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc

    return {
        "dispute_id": disp.id,
        "payment_id": disp.payment_id,
        "order_id": disp.order_id,
        "gateway_dispute_id": disp.gateway_dispute_id,
        "amount_minor": disp.amount_minor,
        "currency": disp.currency,
        "status": disp.status,
        "flagged_for_admin": disp.flagged_for_admin,
    }


@router.get("/admin/disputes")
async def list_flagged_disputes(
    _: str = Depends(require_admin_actor),
    service: RefundAndDisputeService = Depends(get_refund_dispute_service),
) -> dict[str, Any]:
    disputes = service.list_flagged_disputes()
    return {
        "disputes": [
            {
                "id": d.id,
                "payment_id": d.payment_id,
                "order_id": d.order_id,
                "account_id": d.account_id,
                "gateway_dispute_id": d.gateway_dispute_id,
                "amount_minor": d.amount_minor,
                "currency": d.currency,
                "reason": d.reason,
                "source": d.source,
                "status": d.status,
                "flagged_for_admin": d.flagged_for_admin,
            }
            for d in disputes
        ]
    }


@router.post("/admin/disputes/{dispute_id}/resolve")
async def resolve_dispute(
    dispute_id: str,
    body: ResolveDisputeRequest,
    actor_id: str = Depends(require_admin_actor),
    service: RefundAndDisputeService = Depends(get_refund_dispute_service),
) -> dict[str, Any]:
    try:
        disp = service.resolve_dispute(
            dispute_id=dispute_id,
            outcome=body.outcome,
            actor_id=actor_id,
        )
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "dispute_id": disp.id,
        "payment_id": disp.payment_id,
        "status": disp.status,
        "flagged_for_admin": disp.flagged_for_admin,
    }


@router.post("/admin/reconcile")
async def trigger_reconciliation(
    _: str = Depends(require_admin_actor),
    service: ReconciliationService = Depends(get_reconciliation_service),
) -> dict[str, int]:
    summary = service.reconcile_stale_payments()
    return {
        "checked": summary.checked,
        "settled": summary.settled,
        "failed": summary.failed,
        "still_pending": summary.still_pending,
        "disputed": summary.disputed,
        "errors": summary.errors,
    }


@router.get("/admin/flagged-transactions")
async def list_flagged_transactions(
    status_filter: str | None = None,
    _: SupabasePrincipal = Depends(require_compliance_reader),
    service: ComplianceMonitoringService = Depends(get_compliance_service),
) -> list[dict[str, Any]]:
    """Return compliance/AML flagged transactions (`large_amount`, `velocity`, etc.)."""
    records = service.list_flagged_transactions(status=status_filter)
    return [
        {
            "id": r.id,
            "transfer_id": r.transfer_id,
            "payment_id": r.payment_id,
            "user_id": r.user_id,
            "account_id": r.account_id,
            "rule": r.rule,
            "severity": r.severity,
            "amount_minor": r.amount_minor,
            "currency": r.currency,
            "details": r.details_json,
            "status": r.status,
            "reviewed_by": r.reviewed_by,
            "reviewed_at": r.reviewed_at.isoformat() if r.reviewed_at else None,
            "resolution_note": r.resolution_note,
            "created_at": r.created_at.isoformat(),
        }
        for r in records
    ]


@router.post("/admin/flagged-transactions/{flag_id}/resolve")
async def resolve_flagged_transaction(
    flag_id: str,
    body: ResolveFlaggedTransactionRequest,
    actor_id: str = Depends(require_admin_actor),
    service: ComplianceMonitoringService = Depends(get_compliance_service),
) -> dict[str, Any]:
    """Admin triage endpoint to mark a compliance alert reviewed, cleared, or escalated."""
    try:
        updated = service.resolve_flagged_transaction(
            flag_id=flag_id,
            status=body.status,
            actor_id=actor_id,
            resolution_note=body.resolution_note,
        )
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "id": updated.id,
        "status": updated.status,
        "rule": updated.rule,
        "reviewed_by": updated.reviewed_by,
        "reviewed_at": updated.reviewed_at.isoformat() if updated.reviewed_at else None,
        "resolution_note": updated.resolution_note,
    }


@router.post("/admin/webhooks/retry-dead-letters")
async def retry_dead_letters(
    _: str = Depends(require_admin_actor),
    webhook_service: GlobalPaymentsWebhookService = Depends(get_webhook_service),
) -> dict[str, int]:
    """Admin endpoint to replay due dead-letter webhook events with backoff."""
    resolved = webhook_service.retry_due_dead_letters()
    return {"resolved": resolved}


@router.get("/admin/dead-letters")
async def list_dead_letters(
    limit: int = Query(default=100, ge=1, le=500),
    _: str = Depends(require_admin_actor),
    repository: BankingRepository = Depends(get_banking_repository),
) -> dict[str, Any]:
    """Admin inspection of redacted dead-letter webhook events."""
    records = repository.list_dead_letters(limit=limit)
    return {
        "dead_letters": [
            {
                "id": d.id,
                "event_key": d.event_key,
                "channel": d.channel,
                "payload_redacted": d.payload_redacted,
                "error_message": d.error_message,
                "retry_count": d.retry_count,
                "max_retries": d.max_retries,
                "next_retry_at": d.next_retry_at.isoformat(),
                "status": d.status,
            }
            for d in records
        ]
    }


@router.get("/admin/audit-logs")
async def list_audit_logs(
    limit: int = Query(default=100, ge=1, le=500),
    _: str = Depends(require_admin_actor),
    repository: BankingRepository = Depends(get_banking_repository),
) -> dict[str, Any]:
    """Admin inspection of redacted security and financial audit logs."""
    rows = repository.list_audit_logs(limit=limit)
    items: list[dict[str, Any]] = []
    for row in rows:
        details = row.get("details_redacted")
        if isinstance(details, str):
            try:
                details = json.loads(details)
            except ValueError:
                pass
        items.append(
            {
                "id": str(row["id"]),
                "actor_id": row["actor_id"],
                "action": row["action"],
                "entity_type": row["entity_type"],
                "entity_id": row["entity_id"],
                "ip_address": row.get("ip_address"),
                "details_redacted": details,
                "created_at": row["created_at"],
            }
        )
    return {"audit_logs": items}
