from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any

from app.core.config import Settings
from app.core.security import InMemoryRateLimiter, enforce_step_up_2fa
from app.providers.base import ProviderValidationError
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.storage.fx_repository import (
    FxRepository,
    SqliteFxRepository,
    TransferIdempotencyConflictError,
    TransferRecord,
)
from app.storage.repository import AccountRecord, BankingRepository, SqliteBankingRepository


@dataclass(frozen=True)
class LedgerEntryView:
    id: str
    journal_id: str
    account_id: str | None
    system_account: str | None
    direction: str
    amount_minor: int
    currency: str
    reference_type: str
    reference_id: str
    description: str
    created_at: str


@dataclass(frozen=True)
class LedgerInvariantReport:
    balanced: bool
    unbalanced_journals: list[dict[str, Any]]
    negative_accounts: list[str]
    total_journals: int


class LedgerService:
    """Double-entry ledger service enforcing balanced journals, row locking, and idempotency."""

    def __init__(
        self,
        *,
        banking_repository: BankingRepository,
        fx_repository: FxRepository,
        settings: Settings,
        rate_limiter: InMemoryRateLimiter | None = None,
        compliance_service: Any = None,
    ) -> None:
        self.banking_repository = banking_repository
        self.fx_repository = fx_repository
        self.settings = settings
        self.rate_limiter = rate_limiter or InMemoryRateLimiter(max_requests=60, window_seconds=60)
        self.compliance_service = compliance_service

    def transfer_same_currency(
        self,
        *,
        user_id: str,
        source_account_id: str,
        target_account_id: str | None = None,
        to_iban: str | None = None,
        amount_minor: int,
        idempotency_key: str,
        step_up_verified: bool = False,
        now: datetime | None = None,
    ) -> TransferRecord:
        clean_idem = (idempotency_key or "").strip()
        if not clean_idem:
            raise IdempotencyMissingError("Idempotency-Key header is required")
        if amount_minor <= 0:
            raise ProviderValidationError("amount_minor must be a positive integer")

        self.rate_limiter.check(f"ledger_transfer:{user_id}")

        src = self.banking_repository.get_account(source_account_id)
        if src is None:
            raise ProviderValidationError("Source or target account not found")
        if target_account_id:
            dst = self.banking_repository.get_account(target_account_id)
        elif to_iban:
            dst = self.banking_repository.get_account_by_iban(to_iban)
        else:
            raise ProviderValidationError("target_account_id or to_iban is required")
        if dst is None:
            raise ProviderValidationError("Source or target account not found")
        if src.user_id != user_id:
            raise PermissionError("Source account does not belong to authenticated user")
        if src.currency != dst.currency:
            raise ProviderValidationError(
                f"Same-currency transfer requires matching currencies ({src.currency} vs {dst.currency})"
            )

        enforce_step_up_2fa(
            amount_minor=amount_minor,
            currency=src.currency,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
            threshold_eur_minor=self.settings.step_up_2fa_threshold_eur_minor,
            step_up_verified=step_up_verified,
        )

        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        try:
            transfer = self.fx_repository.execute_transfer(
                user_id=user_id,
                source_account_id=source_account_id,
                target_account_id=dst.id,
                source_amount_minor=amount_minor,
                quote_id=None,
                idempotency_key=f"{user_id}:{clean_idem}",
                now=current,
            )
            if self.compliance_service is not None:
                self.compliance_service.evaluate_transfer(transfer, now=current)
            return transfer
        except TransferIdempotencyConflictError as exc:
            raise IdempotencyConflictError(str(exc)) from exc
        except (ValueError, KeyError) as exc:
            raise ProviderValidationError(str(exc)) from exc

    def list_accounts_for_user(self, user_id: str) -> list[AccountRecord]:
        if isinstance(self.banking_repository, SqliteBankingRepository):
            rows = self.banking_repository.conn.execute(
                "SELECT * FROM accounts WHERE user_id = ? ORDER BY currency ASC",
                (user_id,),
            ).fetchall()
            return [self.banking_repository._row_to_account(r) for r in rows]
        with self.banking_repository._connect() as conn, conn.cursor() as cur:  # type: ignore[attr-defined]
            cur.execute("SELECT * FROM accounts WHERE user_id = %s ORDER BY currency ASC", (user_id,))
            return [self.banking_repository._row_to_account(r) for r in cur.fetchall()]  # type: ignore[attr-defined]

    def list_ledger_entries_for_account(self, *, user_id: str, account_id: str) -> list[LedgerEntryView]:
        acct = self.banking_repository.get_account(account_id)
        if acct is None or acct.user_id != user_id:
            raise PermissionError("Account not found or access denied")

        if isinstance(self.banking_repository, SqliteBankingRepository):
            rows = self.banking_repository.conn.execute(
                "SELECT * FROM ledger_entries WHERE account_id = ? ORDER BY created_at DESC",
                (account_id,),
            ).fetchall()
            return [
                LedgerEntryView(
                    id=r["id"],
                    journal_id=r["journal_id"],
                    account_id=r["account_id"],
                    system_account=r["system_account"],
                    direction=r["direction"],
                    amount_minor=int(r["amount_minor"]),
                    currency=r["currency"],
                    reference_type=r["reference_type"],
                    reference_id=r["reference_id"],
                    description=r["description"],
                    created_at=r["created_at"],
                )
                for r in rows
            ]

        with self.banking_repository._connect() as conn, conn.cursor() as cur:  # type: ignore[attr-defined]
            cur.execute(
                "SELECT * FROM ledger_entries WHERE account_id = %s ORDER BY created_at DESC",
                (account_id,),
            )
            return [
                LedgerEntryView(
                    id=str(r["id"]),
                    journal_id=str(r["journal_id"]),
                    account_id=str(r["account_id"]) if r["account_id"] else None,
                    system_account=r["system_account"],
                    direction=r["direction"],
                    amount_minor=int(r["amount_minor"]),
                    currency=r["currency"],
                    reference_type=r["reference_type"],
                    reference_id=r["reference_id"],
                    description=r["description"],
                    created_at=r["created_at"].isoformat(),
                )
                for r in cur.fetchall()
            ]

    def verify_double_entry_invariants(self) -> LedgerInvariantReport:
        """Verify every journal_id has SUM(CREDIT) == SUM(DEBIT) per currency and no negative balances."""
        if isinstance(self.banking_repository, SqliteBankingRepository):
            conn = self.banking_repository.conn
            with (self.fx_repository._tx_lock if isinstance(self.fx_repository, SqliteFxRepository) else _NullCtx()):
                journal_rows = conn.execute(
                    """
                    SELECT journal_id, currency,
                           SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END) AS net_minor,
                           COUNT(*) AS entry_count
                    FROM ledger_entries
                    GROUP BY journal_id, currency
                    """
                ).fetchall()
                neg_rows = conn.execute(
                    "SELECT id FROM accounts WHERE balance_minor < 0 OR balance_minor < frozen_minor"
                ).fetchall()
            unbalanced = [
                {
                    "journal_id": r["journal_id"],
                    "currency": r["currency"],
                    "net_minor": int(r["net_minor"]),
                    "entry_count": int(r["entry_count"]),
                }
                for r in journal_rows
                if int(r["net_minor"]) != 0
            ]
            negatives = [str(r["id"]) for r in neg_rows]
            return LedgerInvariantReport(
                balanced=(len(unbalanced) == 0 and len(negatives) == 0),
                unbalanced_journals=unbalanced,
                negative_accounts=negatives,
                total_journals=len(journal_rows),
            )

        with self.banking_repository._connect() as conn, conn.cursor() as cur:  # type: ignore[attr-defined]
            cur.execute(
                """
                SELECT journal_id::text, currency,
                       SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END) AS net_minor,
                       COUNT(*) AS entry_count
                FROM ledger_entries
                GROUP BY journal_id, currency
                """
            )
            journal_rows = cur.fetchall()
            cur.execute("SELECT id::text FROM accounts WHERE balance_minor < 0 OR balance_minor < frozen_minor")
            neg_rows = cur.fetchall()

        unbalanced = [
            {
                "journal_id": r["journal_id"],
                "currency": r["currency"],
                "net_minor": int(r["net_minor"]),
                "entry_count": int(r["entry_count"]),
            }
            for r in journal_rows
            if int(r["net_minor"]) != 0
        ]
        negatives = [str(r["id"]) for r in neg_rows]
        return LedgerInvariantReport(
            balanced=(len(unbalanced) == 0 and len(negatives) == 0),
            unbalanced_journals=unbalanced,
            negative_accounts=negatives,
            total_journals=len(journal_rows),
        )


class _NullCtx:
    def __enter__(self) -> None:
        return None

    def __exit__(self, *args: object) -> None:
        return None
