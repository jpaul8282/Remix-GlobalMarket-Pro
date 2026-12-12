from __future__ import annotations

import logging
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone

from app.providers.base import PaymentProvider, PaymentProviderError
from app.storage.repository import BankingRepository

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class ReconciliationSummary:
    checked: int
    settled: int
    failed: int
    still_pending: int
    errors: int
    disputed: int = 0


class ReconciliationService:
    """Periodic worker finding payments stuck pending > 15 minutes and settling/failing via gateway API."""

    def __init__(
        self,
        *,
        provider: PaymentProvider,
        repository: BankingRepository,
        stale_after_minutes: int = 15,
    ) -> None:
        self.provider = provider
        self.repository = repository
        self.stale_after_minutes = stale_after_minutes

    def reconcile_stale_payments(self, *, now: datetime | None = None) -> ReconciliationSummary:
        current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        cutoff = current - timedelta(minutes=self.stale_after_minutes)
        stale = self.repository.list_stale_pending_payments(cutoff)

        settled = 0
        failed = 0
        still_pending = 0
        errors = 0
        disputed = 0

        for payment in stale:
            try:
                gw_status = self.provider.get_transaction_status(
                    order_id=payment.order_id,
                    gateway_transaction_id=payment.gateway_transaction_id,
                )
                if gw_status.currency and gw_status.currency != payment.currency:
                    raise PaymentProviderError(
                        f"Currency mismatch during reconciliation for {payment.order_id}"
                    )
                if gw_status.amount_minor is not None and gw_status.amount_minor != payment.amount_minor:
                    raise PaymentProviderError(
                        f"Amount mismatch during reconciliation for {payment.order_id}"
                    )

                event_key = f"gp:reconciliation:{payment.order_id}:{gw_status.status}:{current.strftime('%Y%m%d%H%M')}"

                if gw_status.status == "succeeded":
                    tx_id = gw_status.gateway_transaction_id or f"RECON-{payment.order_id}"
                    res = self.repository.apply_verified_topup_result(
                        order_id=payment.order_id,
                        gateway_transaction_id=tx_id,
                        result_status="success",
                        event_key=event_key,
                    )
                    self.repository.record_gp_event(
                        event_key=event_key,
                        order_id=payment.order_id,
                        gateway_transaction_id=tx_id,
                        channel="reconciliation",
                        event_type="reconciliation.succeeded",
                        result_code=gw_status.raw_code or "00",
                        verified=True,
                        processing_status="processed",
                        raw_payload_redacted={"order_id": payment.order_id, "status": "succeeded"},
                    )
                    if res == "settled":
                        settled += 1
                elif gw_status.status == "failed":
                    self.repository.apply_verified_topup_result(
                        order_id=payment.order_id,
                        gateway_transaction_id=gw_status.gateway_transaction_id,
                        result_status="failed",
                        failure_code=gw_status.raw_code or "reconciled_failed",
                        failure_message=gw_status.message or "Marked failed during reconciliation",
                        event_key=event_key,
                    )
                    self.repository.record_gp_event(
                        event_key=event_key,
                        order_id=payment.order_id,
                        gateway_transaction_id=gw_status.gateway_transaction_id,
                        channel="reconciliation",
                        event_type="reconciliation.failed",
                        result_code=gw_status.raw_code or "FAILED",
                        verified=True,
                        processing_status="processed",
                        raw_payload_redacted={"order_id": payment.order_id, "status": "failed"},
                    )
                    failed += 1
                elif gw_status.status == "disputed":
                    self.repository.open_dispute_and_freeze(
                        payment_id=payment.id,
                        gateway_dispute_id=f"DISP-{payment.order_id}",
                        amount_minor=payment.amount_minor,
                        reason=gw_status.message or "Reconciled chargeback",
                        source="webhook",
                        actor_id="system:reconciliation",
                    )
                    disputed += 1
                else:
                    still_pending += 1
            except Exception as exc:
                errors += 1
                logger.warning("Reconciliation error for order_id=%s: %s", payment.order_id, exc)
                self.repository.write_audit_log(
                    actor_id="system:reconciliation",
                    action="reconciliation.error",
                    entity_type="payment",
                    entity_id=payment.id,
                    details_redacted={"order_id": payment.order_id, "error": str(exc)},
                )

        return ReconciliationSummary(
            checked=len(stale),
            settled=settled,
            failed=failed,
            still_pending=still_pending,
            errors=errors,
            disputed=disputed,
        )
