from __future__ import annotations

import hashlib
import json
import uuid

from app.providers.base import PaymentProvider, PaymentProviderError, ProviderValidationError
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.storage.repository import BankingRepository, DisputeRecord, RefundRecord


class RefundAndDisputeService:
    """Handles idempotent admin refunds (full/partial) and chargeback/dispute fund freezes."""

    def __init__(self, *, provider: PaymentProvider, repository: BankingRepository) -> None:
        self.provider = provider
        self.repository = repository

    def refund_payment(
        self,
        *,
        payment_id: str,
        amount_minor: int | None,
        reason: str,
        idempotency_key: str,
        actor_id: str,
    ) -> RefundRecord:
        clean_idem = (idempotency_key or "").strip()
        if not clean_idem:
            raise IdempotencyMissingError("Idempotency-Key header is required for refunds")

        payment = self.repository.get_payment_by_id(payment_id)
        if payment is None:
            raise ProviderValidationError(f"Payment not found: {payment_id}")

        remaining = payment.amount_minor - payment.refunded_minor
        refund_amount = remaining if amount_minor is None else amount_minor
        if refund_amount <= 0 or refund_amount > remaining:
            raise ProviderValidationError(
                f"Refund amount {refund_amount} exceeds remaining refundable balance {remaining}"
            )
        if payment.status not in {"succeeded", "partially_refunded"}:
            raise ProviderValidationError(f"Payment cannot be refunded in status '{payment.status}'")

        req_hash = hashlib.sha256(
            json.dumps(
                {"payment_id": payment_id, "amount_minor": refund_amount, "reason": reason},
                sort_keys=True,
            ).encode("utf-8")
        ).hexdigest()
        scope = f"refund:{payment_id}"
        existing_idem = self.repository.get_idempotency_record(scope, clean_idem)
        if existing_idem is not None:
            if existing_idem.request_hash != req_hash:
                raise IdempotencyConflictError("Idempotency-Key reused with different refund parameters")
            cached = existing_idem.response_json
            return RefundRecord(
                id=str(cached["id"]),
                payment_id=str(cached["payment_id"]),
                order_id=str(cached["order_id"]),
                gateway_refund_id=str(cached["gateway_refund_id"]),
                amount_minor=int(cached["amount_minor"]),
                currency=str(cached["currency"]),
                reason=str(cached["reason"]),
                status=str(cached["status"]),
                idempotency_key=str(cached["idempotency_key"]),
                actor_id=str(cached["actor_id"]),
            )

        gw_tx_id = payment.gateway_transaction_id or payment.order_id
        gw_refund = self.provider.refund_payment(
            order_id=payment.order_id,
            gateway_transaction_id=gw_tx_id,
            amount_minor=refund_amount,
            currency=payment.currency,
            idempotency_key=clean_idem,
            reason=reason,
        )
        if gw_refund.status != "succeeded":
            self.repository.write_audit_log(
                actor_id=actor_id,
                action="payment.refund_failed",
                entity_type="payment",
                entity_id=payment.id,
                details_redacted={
                    "order_id": payment.order_id,
                    "amount_minor": refund_amount,
                    "message": gw_refund.message,
                },
            )
            raise PaymentProviderError(f"Gateway rejected refund: {gw_refund.message}")

        record = self.repository.apply_verified_refund(
            payment_id=payment.id,
            gateway_refund_id=gw_refund.gateway_refund_id or f"RF-{uuid.uuid4().hex[:10].upper()}",
            amount_minor=refund_amount,
            currency=payment.currency,
            reason=reason,
            idempotency_key=clean_idem,
            actor_id=actor_id,
        )
        self.repository.save_idempotency_record(
            scope,
            clean_idem,
            req_hash,
            {
                "id": record.id,
                "payment_id": record.payment_id,
                "order_id": record.order_id,
                "gateway_refund_id": record.gateway_refund_id,
                "amount_minor": record.amount_minor,
                "currency": record.currency,
                "reason": record.reason,
                "status": record.status,
                "idempotency_key": record.idempotency_key,
                "actor_id": record.actor_id,
            },
        )
        return record

    def open_manual_dispute(
        self,
        *,
        payment_id: str,
        amount_minor: int | None,
        reason: str,
        actor_id: str,
        gateway_dispute_id: str | None = None,
    ) -> DisputeRecord:
        payment = self.repository.get_payment_by_id(payment_id)
        if payment is None:
            raise ProviderValidationError(f"Payment not found: {payment_id}")
        dispute_amt = payment.amount_minor if amount_minor is None else amount_minor
        if dispute_amt <= 0 or dispute_amt > payment.amount_minor:
            raise ProviderValidationError("Dispute amount_minor out of bounds")
        return self.repository.open_dispute_and_freeze(
            payment_id=payment.id,
            gateway_dispute_id=gateway_dispute_id or f"ADMIN-DISP-{uuid.uuid4().hex[:10].upper()}",
            amount_minor=dispute_amt,
            reason=reason,
            source="manual_admin",
            actor_id=actor_id,
        )

    def list_flagged_disputes(self) -> list[DisputeRecord]:
        return self.repository.list_flagged_disputes()

    def resolve_dispute(self, *, dispute_id: str, outcome: str, actor_id: str) -> DisputeRecord:
        return self.repository.resolve_dispute(dispute_id, outcome=outcome, actor_id=actor_id)
