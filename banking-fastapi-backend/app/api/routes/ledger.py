from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.api.dependencies import get_current_principal, require_admin_actor
from app.core.jwt_auth import SupabasePrincipal
from app.services.ledger_service import LedgerService

router = APIRouter(tags=["ledger-accounts"])


def get_ledger_service(request: Request) -> LedgerService:
    svc = getattr(request.app.state, "ledger_service", None)
    if svc is None:
        raise HTTPException(status_code=500, detail="LedgerService not configured")
    return svc


@router.get("/auth/me")
async def auth_me(principal: SupabasePrincipal = Depends(get_current_principal)) -> dict[str, Any]:
    """Verify Supabase JWT and return authenticated principal claims."""
    return {
        "user_id": principal.user_id,
        "role": principal.role,
        "email": principal.email,
        "aal": principal.aal,
        "step_up_verified": principal.is_step_up_aal2,
    }


@router.get("/accounts")
async def list_accounts(
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: LedgerService = Depends(get_ledger_service),
) -> dict[str, Any]:
    """List accounts owned by the authenticated Supabase user."""
    accounts = service.list_accounts_for_user(principal.user_id)
    return {
        "accounts": [
            {
                "id": a.id,
                "currency": a.currency,
                "iban": a.iban,
                "balance_minor": a.balance_minor,
                "frozen_minor": a.frozen_minor,
                "available_minor": a.balance_minor - a.frozen_minor,
                "status": a.status,
            }
            for a in accounts
        ]
    }


@router.get("/accounts/{account_id}/ledger")
async def get_account_ledger(
    account_id: str,
    principal: SupabasePrincipal = Depends(get_current_principal),
    service: LedgerService = Depends(get_ledger_service),
) -> dict[str, Any]:
    """Return immutable double-entry ledger lines for an owned account."""
    try:
        entries = service.list_ledger_entries_for_account(
            user_id=principal.user_id,
            account_id=account_id,
        )
    except PermissionError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc

    return {
        "account_id": account_id,
        "entries": [
            {
                "id": e.id,
                "journal_id": e.journal_id,
                "direction": e.direction,
                "amount_minor": e.amount_minor,
                "currency": e.currency,
                "reference_type": e.reference_type,
                "reference_id": e.reference_id,
                "description": e.description,
                "created_at": e.created_at,
            }
            for e in entries
        ],
    }


@router.get("/ledger/verify")
async def verify_ledger_invariants(
    _: str = Depends(require_admin_actor),
    service: LedgerService = Depends(get_ledger_service),
) -> dict[str, Any]:
    """Verify zero-sum double-entry invariants across all ledger journals and account balances."""
    report = service.verify_double_entry_invariants()
    return {
        "balanced": report.balanced,
        "total_journals": report.total_journals,
        "unbalanced_journals": report.unbalanced_journals,
        "negative_accounts": report.negative_accounts,
    }
