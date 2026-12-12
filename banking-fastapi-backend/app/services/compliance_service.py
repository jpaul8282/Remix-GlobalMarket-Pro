from __future__ import annotations

from datetime import datetime, timedelta, timezone

from app.core.config import Settings
from app.core.security import requires_step_up_2fa
from app.storage.compliance_repository import ComplianceRepository, FlaggedTransactionRecord
from app.storage.fx_repository import TransferRecord
from app.storage.repository import BankingRepository, PaymentRecord

ALLOWED_FLAG_RESOLUTIONS = {"reviewed", "cleared", "escalated"}


class ComplianceMonitoringService:
    """Evaluates AML/fraud monitoring rules (`large_amount`, `velocity`) on settled transfers and top-ups."""

    def __init__(
        self,
        *,
        compliance_repository: ComplianceRepository,
        banking_repository: BankingRepository,
        settings: Settings,
        large_amount_threshold_eur_minor: int = 500_000,  # EUR 5,000.00
        velocity_window_seconds: int = 600,
        velocity_max_transfers: int = 5,
    ) -> None:
        self.compliance_repository = compliance_repository
        self.banking_repository = banking_repository
        self.settings = settings
        self.large_amount_threshold_eur_minor = large_amount_threshold_eur_minor
        self.velocity_window_seconds = velocity_window_seconds
        self.velocity_max_transfers = velocity_max_transfers

    def evaluate_transfer(
        self,
        transfer: TransferRecord,
        *,
        now: datetime | None = None,
    ) -> list[FlaggedTransactionRecord]:
        current = (now or transfer.created_at or datetime.now(timezone.utc)).astimezone(timezone.utc)
        flags: list[FlaggedTransactionRecord] = []

        # Rule 1: large_amount (> EUR 5,000 equivalent)
        if requires_step_up_2fa(
            amount_minor=transfer.source_amount_minor,
            currency=transfer.source_currency,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
            threshold_eur_minor=self.large_amount_threshold_eur_minor,
        ):
            flag = self.compliance_repository.record_flagged_transaction(
                transfer_id=transfer.id,
                payment_id=None,
                user_id=transfer.user_id,
                account_id=transfer.source_account_id,
                rule="large_amount",
                severity="high",
                amount_minor=transfer.source_amount_minor,
                currency=transfer.source_currency,
                details_json={
                    "threshold_eur_minor": self.large_amount_threshold_eur_minor,
                    "source_currency": transfer.source_currency,
                    "source_amount_minor": transfer.source_amount_minor,
                },
                created_at=current,
            )
            flags.append(flag)
            self.banking_repository.write_audit_log(
                actor_id="system:compliance",
                action="compliance.transaction_flagged",
                entity_type="transfer",
                entity_id=transfer.id,
                details_redacted={
                    "rule": "large_amount",
                    "severity": "high",
                    "amount_minor": transfer.source_amount_minor,
                    "currency": transfer.source_currency,
                },
            )

        # Rule 2: velocity (6th+ transfer within rolling window)
        since = current - timedelta(seconds=self.velocity_window_seconds)
        recent_count = self.compliance_repository.count_user_transfers_since(transfer.user_id, since)
        if recent_count > self.velocity_max_transfers:
            flag = self.compliance_repository.record_flagged_transaction(
                transfer_id=transfer.id,
                payment_id=None,
                user_id=transfer.user_id,
                account_id=transfer.source_account_id,
                rule="velocity",
                severity="medium",
                amount_minor=transfer.source_amount_minor,
                currency=transfer.source_currency,
                details_json={
                    "recent_count": recent_count,
                    "window_seconds": self.velocity_window_seconds,
                    "max_transfers_before_flag": self.velocity_max_transfers,
                },
                created_at=current,
            )
            flags.append(flag)
            self.banking_repository.write_audit_log(
                actor_id="system:compliance",
                action="compliance.transaction_flagged",
                entity_type="transfer",
                entity_id=transfer.id,
                details_redacted={
                    "rule": "velocity",
                    "severity": "medium",
                    "recent_count": recent_count,
                },
            )

        return flags

    def evaluate_payment(
        self,
        payment: PaymentRecord,
        *,
        now: datetime | None = None,
    ) -> list[FlaggedTransactionRecord]:
        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        flags: list[FlaggedTransactionRecord] = []
        if requires_step_up_2fa(
            amount_minor=payment.amount_minor,
            currency=payment.currency,
            minor_unit_decimals=self.settings.globalpayments.minor_unit_decimals,
            threshold_eur_minor=self.large_amount_threshold_eur_minor,
        ):
            flag = self.compliance_repository.record_flagged_transaction(
                transfer_id=None,
                payment_id=payment.id,
                user_id=payment.user_id,
                account_id=payment.account_id,
                rule="large_amount",
                severity="high",
                amount_minor=payment.amount_minor,
                currency=payment.currency,
                details_json={
                    "threshold_eur_minor": self.large_amount_threshold_eur_minor,
                    "provider": payment.provider,
                    "order_id": payment.order_id,
                    "method": payment.method,
                },
                created_at=current,
            )
            flags.append(flag)
            self.banking_repository.write_audit_log(
                actor_id="system:compliance",
                action="compliance.payment_flagged",
                entity_type="payment",
                entity_id=payment.id,
                details_redacted={
                    "rule": "large_amount",
                    "severity": "high",
                    "amount_minor": payment.amount_minor,
                    "currency": payment.currency,
                    "order_id": payment.order_id,
                },
            )
        return flags

    def resolve_flagged_transaction(
        self,
        *,
        flag_id: str,
        status: str,
        actor_id: str,
        resolution_note: str = "",
        now: datetime | None = None,
    ) -> FlaggedTransactionRecord:
        norm = status.strip().lower()
        if norm not in ALLOWED_FLAG_RESOLUTIONS:
            raise ValueError(
                f"Invalid resolution status '{status}'. Expected one of: {sorted(ALLOWED_FLAG_RESOLUTIONS)}"
            )
        updated = self.compliance_repository.resolve_flagged_transaction(
            flag_id,
            status=norm,
            actor_id=actor_id,
            resolution_note=resolution_note.strip(),
            reviewed_at=now,
        )
        self.banking_repository.write_audit_log(
            actor_id=actor_id,
            action="compliance.flag_resolved",
            entity_type="flagged_transaction",
            entity_id=flag_id,
            details_redacted={
                "status": norm,
                "rule": updated.rule,
                "resolution_note": resolution_note.strip(),
            },
        )
        return updated

    def list_flagged_transactions(self, *, status: str | None = None) -> list[FlaggedTransactionRecord]:
        return self.compliance_repository.list_flagged_transactions(status=status)
