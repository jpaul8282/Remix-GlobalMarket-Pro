from __future__ import annotations

import json
import sqlite3
import uuid
from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any, Mapping

from app.core.redaction import redact_payload


@dataclass(frozen=True)
class PaymentRecord:
    id: str
    account_id: str
    user_id: str
    provider: str
    order_id: str
    gateway_transaction_id: str | None
    amount_minor: int
    refunded_minor: int
    currency: str
    method: str
    integration_style: str
    status: str
    idempotency_key: str


@dataclass(frozen=True)
class AccountRecord:
    id: str
    user_id: str
    currency: str
    balance_minor: int
    frozen_minor: int
    status: str
    iban: str | None = None


@dataclass(frozen=True)
class DeadLetterRecord:
    id: str
    event_key: str
    channel: str
    payload_redacted: dict[str, Any]
    error_message: str
    retry_count: int
    max_retries: int
    next_retry_at: datetime
    status: str


@dataclass(frozen=True)
class IdempotencyRecord:
    scope: str
    idempotency_key: str
    request_hash: str
    response_json: dict[str, Any]


@dataclass(frozen=True)
class RefundRecord:
    id: str
    payment_id: str
    order_id: str
    gateway_refund_id: str
    amount_minor: int
    currency: str
    reason: str
    status: str
    idempotency_key: str
    actor_id: str


@dataclass(frozen=True)
class DisputeRecord:
    id: str
    payment_id: str
    order_id: str
    account_id: str
    gateway_dispute_id: str
    amount_minor: int
    currency: str
    reason: str
    source: str
    status: str
    flagged_for_admin: bool


class BankingRepository(ABC):
    """Transactional storage contract backed by Supabase/PostgreSQL (and SQLite for local tests)."""

    @abstractmethod
    def create_pending_payment(
        self,
        *,
        account_id: str,
        user_id: str,
        provider: str,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        idempotency_key: str,
        integration_style: str = "hpp",
    ) -> PaymentRecord: ...

    @abstractmethod
    def get_payment_by_order_id(self, order_id: str) -> PaymentRecord | None: ...

    @abstractmethod
    def get_account(self, account_id: str) -> AccountRecord | None: ...

    @abstractmethod
    def get_account_for_user(self, user_id: str, currency: str) -> AccountRecord | None: ...

    @abstractmethod
    def get_account_by_iban(self, iban: str) -> AccountRecord | None: ...

    @abstractmethod
    def get_idempotency_record(self, scope: str, idempotency_key: str) -> IdempotencyRecord | None: ...

    @abstractmethod
    def save_idempotency_record(
        self,
        scope: str,
        idempotency_key: str,
        request_hash: str,
        response_json: Mapping[str, Any],
    ) -> None: ...

    @abstractmethod
    def has_gp_event(self, event_key: str) -> bool: ...

    @abstractmethod
    def record_gp_event(
        self,
        *,
        event_key: str,
        order_id: str | None,
        gateway_transaction_id: str | None,
        channel: str,
        event_type: str,
        result_code: str | None,
        verified: bool,
        processing_status: str,
        raw_payload_redacted: Mapping[str, Any],
    ) -> bool:
        """Insert event row if unique. Returns True if inserted, False if duplicate."""

    @abstractmethod
    def apply_verified_topup_result(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        result_status: str,
        failure_code: str | None = None,
        failure_message: str | None = None,
        event_key: str | None = None,
        raw_payload_redacted: Mapping[str, Any] | None = None,
    ) -> str:
        """Atomically settle or fail a pending payment inside one DB transaction.

        Returns: "settled", "already_settled", "failed", or "ignored".
        """

    @abstractmethod
    def enqueue_dead_letter(
        self,
        *,
        event_key: str,
        channel: str,
        payload_redacted: Mapping[str, Any],
        error_message: str,
        max_retries: int = 5,
    ) -> DeadLetterRecord: ...

    @abstractmethod
    def list_due_dead_letters(self, now: datetime | None = None) -> list[DeadLetterRecord]: ...

    @abstractmethod
    def list_dead_letters(self, limit: int = 100) -> list[DeadLetterRecord]: ...

    @abstractmethod
    def mark_dead_letter_retry(
        self,
        dlq_id: str,
        *,
        resolved: bool,
        error_message: str | None = None,
        now: datetime | None = None,
    ) -> DeadLetterRecord: ...

    @abstractmethod
    def get_payment_by_id(self, payment_id: str) -> PaymentRecord | None: ...

    @abstractmethod
    def list_stale_pending_payments(self, older_than: datetime) -> list[PaymentRecord]: ...

    @abstractmethod
    def apply_verified_refund(
        self,
        *,
        payment_id: str,
        gateway_refund_id: str,
        amount_minor: int,
        currency: str,
        reason: str,
        idempotency_key: str,
        actor_id: str,
    ) -> RefundRecord: ...

    @abstractmethod
    def open_dispute_and_freeze(
        self,
        *,
        payment_id: str,
        gateway_dispute_id: str,
        amount_minor: int,
        reason: str,
        source: str,
        actor_id: str,
    ) -> DisputeRecord: ...

    @abstractmethod
    def list_flagged_disputes(self) -> list[DisputeRecord]: ...

    @abstractmethod
    def resolve_dispute(self, dispute_id: str, *, outcome: str, actor_id: str) -> DisputeRecord: ...

    @abstractmethod
    def write_audit_log(
        self,
        *,
        actor_id: str,
        action: str,
        entity_type: str,
        entity_id: str,
        details_redacted: Mapping[str, Any],
        ip_address: str | None = None,
    ) -> None: ...

    @abstractmethod
    def list_audit_logs(self, limit: int | None = None) -> list[dict[str, Any]]: ...


class SqliteBankingRepository(BankingRepository):
    """SQLite transactional repository mirroring Supabase/PostgreSQL schema & locking semantics."""

    def __init__(self, db_path: str = ":memory:") -> None:
        self.conn = sqlite3.connect(db_path, check_same_thread=False)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys = ON;")
        self._init_schema()

    def _init_schema(self) -> None:
        self.conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS accounts (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                currency TEXT NOT NULL,
                balance_minor INTEGER NOT NULL DEFAULT 0 CHECK (balance_minor >= 0),
                frozen_minor INTEGER NOT NULL DEFAULT 0 CHECK (frozen_minor >= 0),
                status TEXT NOT NULL DEFAULT 'active',
                iban TEXT UNIQUE,
                UNIQUE (user_id, currency)
            );
            CREATE TABLE IF NOT EXISTS ledger_entries (
                id TEXT PRIMARY KEY,
                journal_id TEXT NOT NULL,
                account_id TEXT REFERENCES accounts(id),
                system_account TEXT,
                direction TEXT NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
                amount_minor INTEGER NOT NULL CHECK (amount_minor > 0),
                currency TEXT NOT NULL,
                reference_type TEXT NOT NULL,
                reference_id TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS payments (
                id TEXT PRIMARY KEY,
                account_id TEXT NOT NULL REFERENCES accounts(id),
                user_id TEXT NOT NULL,
                provider TEXT NOT NULL,
                order_id TEXT NOT NULL UNIQUE,
                gateway_transaction_id TEXT,
                amount_minor INTEGER NOT NULL CHECK (amount_minor > 0),
                refunded_minor INTEGER NOT NULL DEFAULT 0,
                currency TEXT NOT NULL,
                method TEXT NOT NULL,
                integration_style TEXT NOT NULL DEFAULT 'hpp',
                status TEXT NOT NULL DEFAULT 'pending',
                idempotency_key TEXT NOT NULL UNIQUE,
                failure_code TEXT,
                failure_message TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                UNIQUE (order_id, gateway_transaction_id)
            );
            CREATE TABLE IF NOT EXISTS gp_events (
                id TEXT PRIMARY KEY,
                event_key TEXT NOT NULL UNIQUE,
                order_id TEXT,
                gateway_transaction_id TEXT,
                channel TEXT NOT NULL,
                event_type TEXT NOT NULL,
                result_code TEXT,
                verified INTEGER NOT NULL DEFAULT 0,
                processing_status TEXT NOT NULL,
                raw_payload_redacted TEXT NOT NULL,
                received_at TEXT NOT NULL,
                processed_at TEXT
            );
            CREATE TABLE IF NOT EXISTS gp_dead_letter_events (
                id TEXT PRIMARY KEY,
                event_key TEXT NOT NULL,
                channel TEXT NOT NULL,
                payload_redacted TEXT NOT NULL,
                error_message TEXT NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0,
                max_retries INTEGER NOT NULL DEFAULT 5,
                next_retry_at TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending_retry',
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS idempotency_records (
                id TEXT PRIMARY KEY,
                scope TEXT NOT NULL,
                idempotency_key TEXT NOT NULL,
                request_hash TEXT NOT NULL,
                response_json TEXT NOT NULL,
                created_at TEXT NOT NULL,
                UNIQUE (scope, idempotency_key)
            );
            CREATE TABLE IF NOT EXISTS refunds (
                id TEXT PRIMARY KEY,
                payment_id TEXT NOT NULL REFERENCES payments(id),
                order_id TEXT NOT NULL,
                gateway_refund_id TEXT NOT NULL,
                amount_minor INTEGER NOT NULL CHECK (amount_minor > 0),
                currency TEXT NOT NULL,
                reason TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'succeeded',
                idempotency_key TEXT NOT NULL UNIQUE,
                actor_id TEXT NOT NULL,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS disputes (
                id TEXT PRIMARY KEY,
                payment_id TEXT NOT NULL REFERENCES payments(id),
                order_id TEXT NOT NULL,
                account_id TEXT NOT NULL REFERENCES accounts(id),
                gateway_dispute_id TEXT NOT NULL,
                amount_minor INTEGER NOT NULL CHECK (amount_minor > 0),
                currency TEXT NOT NULL,
                reason TEXT NOT NULL,
                source TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'open',
                flagged_for_admin INTEGER NOT NULL DEFAULT 1,
                created_at TEXT NOT NULL,
                resolved_at TEXT,
                UNIQUE (payment_id, gateway_dispute_id)
            );
            CREATE TABLE IF NOT EXISTS audit_logs (
                id TEXT PRIMARY KEY,
                actor_id TEXT NOT NULL,
                action TEXT NOT NULL,
                entity_type TEXT NOT NULL,
                entity_id TEXT NOT NULL,
                ip_address TEXT,
                details_redacted TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            """
        )
        self.conn.commit()

    def seed_account(
        self,
        *,
        account_id: str,
        user_id: str,
        currency: str,
        balance_minor: int = 0,
        iban: str | None = None,
    ) -> AccountRecord:
        norm_iban = iban.strip().upper() if iban else None
        self.conn.execute(
            """
            INSERT INTO accounts (id, user_id, currency, balance_minor, frozen_minor, status, iban)
            VALUES (?, ?, ?, ?, 0, 'active', ?)
            """,
            (account_id, user_id, currency.upper(), balance_minor, norm_iban),
        )
        self.conn.commit()
        rec = self.get_account(account_id)
        assert rec is not None
        return rec

    def create_pending_payment(
        self,
        *,
        account_id: str,
        user_id: str,
        provider: str,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        idempotency_key: str,
        integration_style: str = "hpp",
    ) -> PaymentRecord:
        now = datetime.now(timezone.utc).isoformat()
        pid = str(uuid.uuid4())
        self.conn.execute(
            """
            INSERT INTO payments (
                id, account_id, user_id, provider, order_id, gateway_transaction_id,
                amount_minor, refunded_minor, currency, method, integration_style,
                status, idempotency_key, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, NULL, ?, 0, ?, ?, ?, 'pending', ?, ?, ?)
            """,
            (
                pid,
                account_id,
                user_id,
                provider,
                order_id,
                amount_minor,
                currency.upper(),
                method,
                integration_style,
                idempotency_key,
                now,
                now,
            ),
        )
        self.conn.commit()
        rec = self.get_payment_by_order_id(order_id)
        assert rec is not None
        return rec

    def get_payment_by_order_id(self, order_id: str) -> PaymentRecord | None:
        row = self.conn.execute(
            "SELECT * FROM payments WHERE order_id = ?", (order_id,)
        ).fetchone()
        if not row:
            return None
        return PaymentRecord(
            id=row["id"],
            account_id=row["account_id"],
            user_id=row["user_id"],
            provider=row["provider"],
            order_id=row["order_id"],
            gateway_transaction_id=row["gateway_transaction_id"],
            amount_minor=row["amount_minor"],
            refunded_minor=row["refunded_minor"],
            currency=row["currency"],
            method=row["method"],
            integration_style=row["integration_style"],
            status=row["status"],
            idempotency_key=row["idempotency_key"],
        )

    def get_account(self, account_id: str) -> AccountRecord | None:
        row = self.conn.execute("SELECT * FROM accounts WHERE id = ?", (account_id,)).fetchone()
        if not row:
            return None
        return AccountRecord(
            id=row["id"],
            user_id=row["user_id"],
            currency=row["currency"],
            balance_minor=row["balance_minor"],
            frozen_minor=row["frozen_minor"],
            status=row["status"],
            iban=row["iban"] if "iban" in row.keys() else None,
        )

    def get_account_for_user(self, user_id: str, currency: str) -> AccountRecord | None:
        row = self.conn.execute(
            "SELECT * FROM accounts WHERE user_id = ? AND currency = ?",
            (user_id, currency.upper()),
        ).fetchone()
        if not row:
            return None
        return AccountRecord(
            id=row["id"],
            user_id=row["user_id"],
            currency=row["currency"],
            balance_minor=row["balance_minor"],
            frozen_minor=row["frozen_minor"],
            status=row["status"],
            iban=row["iban"] if "iban" in row.keys() else None,
        )

    def get_account_by_iban(self, iban: str) -> AccountRecord | None:
        clean = (iban or "").replace(" ", "").strip().upper()
        if not clean:
            return None
        row = self.conn.execute(
            "SELECT * FROM accounts WHERE UPPER(REPLACE(iban, ' ', '')) = ?",
            (clean,),
        ).fetchone()
        if not row:
            return None
        return AccountRecord(
            id=row["id"],
            user_id=row["user_id"],
            currency=row["currency"],
            balance_minor=row["balance_minor"],
            frozen_minor=row["frozen_minor"],
            status=row["status"],
            iban=row["iban"] if "iban" in row.keys() else None,
        )

    def get_idempotency_record(self, scope: str, idempotency_key: str) -> IdempotencyRecord | None:
        row = self.conn.execute(
            "SELECT * FROM idempotency_records WHERE scope = ? AND idempotency_key = ?",
            (scope, idempotency_key),
        ).fetchone()
        if not row:
            return None
        return IdempotencyRecord(
            scope=row["scope"],
            idempotency_key=row["idempotency_key"],
            request_hash=row["request_hash"],
            response_json=json.loads(row["response_json"]),
        )

    def save_idempotency_record(
        self,
        scope: str,
        idempotency_key: str,
        request_hash: str,
        response_json: Mapping[str, Any],
    ) -> None:
        self.conn.execute(
            """
            INSERT INTO idempotency_records (id, scope, idempotency_key, request_hash, response_json, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (
                str(uuid.uuid4()),
                scope,
                idempotency_key,
                request_hash,
                json.dumps(dict(response_json)),
                datetime.now(timezone.utc).isoformat(),
            ),
        )
        self.conn.commit()

    def list_ledger_entries(self, account_id: str | None = None) -> list[dict[str, Any]]:
        if account_id:
            rows = self.conn.execute(
                "SELECT * FROM ledger_entries WHERE account_id = ? ORDER BY created_at ASC",
                (account_id,),
            ).fetchall()
        else:
            rows = self.conn.execute("SELECT * FROM ledger_entries ORDER BY created_at ASC").fetchall()
        return [dict(r) for r in rows]

    def list_audit_logs(self, limit: int | None = None) -> list[dict[str, Any]]:
        if limit is not None:
            safe_limit = max(1, min(int(limit), 500))
            rows = self.conn.execute(
                "SELECT * FROM audit_logs ORDER BY created_at DESC LIMIT ?",
                (safe_limit,),
            ).fetchall()
        else:
            rows = self.conn.execute("SELECT * FROM audit_logs ORDER BY created_at ASC").fetchall()
        return [dict(r) for r in rows]

    def has_gp_event(self, event_key: str) -> bool:
        row = self.conn.execute(
            "SELECT 1 FROM gp_events WHERE event_key = ?", (event_key,)
        ).fetchone()
        return row is not None

    def record_gp_event(
        self,
        *,
        event_key: str,
        order_id: str | None,
        gateway_transaction_id: str | None,
        channel: str,
        event_type: str,
        result_code: str | None,
        verified: bool,
        processing_status: str,
        raw_payload_redacted: Mapping[str, Any],
    ) -> bool:
        now = datetime.now(timezone.utc).isoformat()
        try:
            self.conn.execute(
                """
                INSERT INTO gp_events (
                    id, event_key, order_id, gateway_transaction_id, channel,
                    event_type, result_code, verified, processing_status,
                    raw_payload_redacted, received_at, processed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    event_key,
                    order_id,
                    gateway_transaction_id,
                    channel,
                    event_type,
                    result_code,
                    1 if verified else 0,
                    processing_status,
                    json.dumps(dict(raw_payload_redacted)),
                    now,
                    now if processing_status == "processed" else None,
                ),
            )
            self.conn.commit()
            return True
        except sqlite3.IntegrityError:
            self.conn.rollback()
            return False

    def apply_verified_topup_result(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        result_status: str,
        failure_code: str | None = None,
        failure_message: str | None = None,
        event_key: str | None = None,
        raw_payload_redacted: Mapping[str, Any] | None = None,
    ) -> str:
        now = datetime.now(timezone.utc).isoformat()
        try:
            self.conn.execute("BEGIN IMMEDIATE")
            row = self.conn.execute(
                "SELECT * FROM payments WHERE order_id = ?", (order_id,)
            ).fetchone()
            if not row:
                self.conn.rollback()
                raise KeyError(f"Payment not found for order_id={order_id}")

            current_status = row["status"]
            if current_status == "succeeded":
                self.conn.commit()
                return "already_settled"

            if result_status == "success":
                if not gateway_transaction_id:
                    self.conn.rollback()
                    raise ValueError("gateway_transaction_id is required to settle a payment")

                existing_tx = self.conn.execute(
                    "SELECT id FROM payments WHERE order_id = ? AND gateway_transaction_id = ? AND status = 'succeeded'",
                    (order_id, gateway_transaction_id),
                ).fetchone()
                if existing_tx:
                    self.conn.commit()
                    return "already_settled"

                self.conn.execute(
                    """
                    UPDATE payments
                    SET status = 'succeeded', gateway_transaction_id = ?, updated_at = ?
                    WHERE order_id = ? AND status IN ('pending', 'processing', 'requires_action')
                    """,
                    (gateway_transaction_id, now, order_id),
                )

                journal_id = str(uuid.uuid4())
                amount_minor = int(row["amount_minor"])
                currency = str(row["currency"])
                account_id = str(row["account_id"])

                # Double-entry balanced ledger: DEBIT clearing, CREDIT customer account
                self.conn.execute(
                    """
                    INSERT INTO ledger_entries (
                        id, journal_id, account_id, system_account, direction,
                        amount_minor, currency, reference_type, reference_id, description, created_at
                    ) VALUES (?, ?, NULL, ?, 'DEBIT', ?, ?, 'topup_settlement', ?, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        journal_id,
                        f"provider_clearing:{row['provider']}:{currency}",
                        amount_minor,
                        currency,
                        order_id,
                        f"Top-up settlement debit from {row['provider']}",
                        now,
                    ),
                )
                self.conn.execute(
                    """
                    INSERT INTO ledger_entries (
                        id, journal_id, account_id, system_account, direction,
                        amount_minor, currency, reference_type, reference_id, description, created_at
                    ) VALUES (?, ?, ?, NULL, 'CREDIT', ?, ?, 'topup_settlement', ?, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        journal_id,
                        account_id,
                        amount_minor,
                        currency,
                        order_id,
                        f"Top-up credit via {row['provider']}",
                        now,
                    ),
                )
                self.conn.execute(
                    "UPDATE accounts SET balance_minor = balance_minor + ? WHERE id = ?",
                    (amount_minor, account_id),
                )
                self.conn.execute(
                    """
                    INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
                    VALUES (?, 'system:webhook', 'payment.settled', 'payment', ?, NULL, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        row["id"],
                        json.dumps(
                            {
                                "order_id": order_id,
                                "gateway_transaction_id": gateway_transaction_id,
                                "amount_minor": amount_minor,
                                "currency": currency,
                                "event_key": event_key,
                            }
                        ),
                        now,
                    ),
                )
                self.conn.commit()
                return "settled"

            if result_status in {"failed", "requires_action", "disputed"}:
                if current_status in {"pending", "processing", "requires_action"}:
                    self.conn.execute(
                        """
                        UPDATE payments
                        SET status = ?, gateway_transaction_id = COALESCE(?, gateway_transaction_id),
                            failure_code = ?, failure_message = ?, updated_at = ?
                        WHERE order_id = ?
                        """,
                        (
                            result_status,
                            gateway_transaction_id or None,
                            failure_code,
                            failure_message,
                            now,
                            order_id,
                        ),
                    )
                    self.conn.commit()
                    return result_status

            self.conn.commit()
            return "ignored"
        except Exception:
            self.conn.rollback()
            raise

    def enqueue_dead_letter(
        self,
        *,
        event_key: str,
        channel: str,
        payload_redacted: Mapping[str, Any],
        error_message: str,
        max_retries: int = 5,
    ) -> DeadLetterRecord:
        now = datetime.now(timezone.utc)
        next_retry = now + timedelta(seconds=60)
        dlq_id = str(uuid.uuid4())
        self.conn.execute(
            """
            INSERT INTO gp_dead_letter_events (
                id, event_key, channel, payload_redacted, error_message,
                retry_count, max_retries, next_retry_at, status, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, 0, ?, ?, 'pending_retry', ?, ?)
            """,
            (
                dlq_id,
                event_key,
                channel,
                json.dumps(dict(payload_redacted)),
                error_message[:500],
                max_retries,
                next_retry.isoformat(),
                now.isoformat(),
                now.isoformat(),
            ),
        )
        self.conn.commit()
        return DeadLetterRecord(
            id=dlq_id,
            event_key=event_key,
            channel=channel,
            payload_redacted=dict(payload_redacted),
            error_message=error_message[:500],
            retry_count=0,
            max_retries=max_retries,
            next_retry_at=next_retry,
            status="pending_retry",
        )

    def list_due_dead_letters(self, now: datetime | None = None) -> list[DeadLetterRecord]:
        cutoff = (now or datetime.now(timezone.utc)).isoformat()
        rows = self.conn.execute(
            """
            SELECT * FROM gp_dead_letter_events
            WHERE status = 'pending_retry' AND next_retry_at <= ?
            ORDER BY next_retry_at ASC
            """,
            (cutoff,),
        ).fetchall()
        return [
            DeadLetterRecord(
                id=r["id"],
                event_key=r["event_key"],
                channel=r["channel"],
                payload_redacted=json.loads(r["payload_redacted"]),
                error_message=r["error_message"],
                retry_count=r["retry_count"],
                max_retries=r["max_retries"],
                next_retry_at=datetime.fromisoformat(r["next_retry_at"]),
                status=r["status"],
            )
            for r in rows
        ]

    def list_dead_letters(self, limit: int = 100) -> list[DeadLetterRecord]:
        safe_limit = max(1, min(int(limit), 500))
        rows = self.conn.execute(
            """
            SELECT * FROM gp_dead_letter_events
            ORDER BY created_at DESC
            LIMIT ?
            """,
            (safe_limit,),
        ).fetchall()
        return [
            DeadLetterRecord(
                id=r["id"],
                event_key=r["event_key"],
                channel=r["channel"],
                payload_redacted=json.loads(r["payload_redacted"]),
                error_message=r["error_message"],
                retry_count=r["retry_count"],
                max_retries=r["max_retries"],
                next_retry_at=datetime.fromisoformat(r["next_retry_at"]),
                status=r["status"],
            )
            for r in rows
        ]

    def mark_dead_letter_retry(
        self,
        dlq_id: str,
        *,
        resolved: bool,
        error_message: str | None = None,
        now: datetime | None = None,
    ) -> DeadLetterRecord:
        current = now or datetime.now(timezone.utc)
        row = self.conn.execute(
            "SELECT * FROM gp_dead_letter_events WHERE id = ?", (dlq_id,)
        ).fetchone()
        if not row:
            raise KeyError(f"Dead-letter event not found: {dlq_id}")

        if resolved:
            self.conn.execute(
                "UPDATE gp_dead_letter_events SET status = 'resolved', updated_at = ? WHERE id = ?",
                (current.isoformat(), dlq_id),
            )
            self.conn.commit()
            return DeadLetterRecord(
                id=row["id"],
                event_key=row["event_key"],
                channel=row["channel"],
                payload_redacted=json.loads(row["payload_redacted"]),
                error_message=row["error_message"],
                retry_count=row["retry_count"],
                max_retries=row["max_retries"],
                next_retry_at=datetime.fromisoformat(row["next_retry_at"]),
                status="resolved",
            )

        next_count = int(row["retry_count"]) + 1
        max_retries = int(row["max_retries"])
        if next_count >= max_retries:
            new_status = "exhausted"
            next_retry = current
        else:
            new_status = "pending_retry"
            backoff_seconds = 60 * (2 ** next_count)
            next_retry = current + timedelta(seconds=backoff_seconds)

        updated_msg = (error_message or row["error_message"])[:500]
        self.conn.execute(
            """
            UPDATE gp_dead_letter_events
            SET retry_count = ?, next_retry_at = ?, status = ?, error_message = ?, updated_at = ?
            WHERE id = ?
            """,
            (next_count, next_retry.isoformat(), new_status, updated_msg, current.isoformat(), dlq_id),
        )
        self.conn.commit()
        return DeadLetterRecord(
            id=row["id"],
            event_key=row["event_key"],
            channel=row["channel"],
            payload_redacted=json.loads(row["payload_redacted"]),
            error_message=updated_msg,
            retry_count=next_count,
            max_retries=max_retries,
            next_retry_at=next_retry,
            status=new_status,
        )

    def get_payment_by_id(self, payment_id: str) -> PaymentRecord | None:
        row = self.conn.execute("SELECT * FROM payments WHERE id = ?", (payment_id,)).fetchone()
        if not row:
            return None
        return PaymentRecord(
            id=row["id"],
            account_id=row["account_id"],
            user_id=row["user_id"],
            provider=row["provider"],
            order_id=row["order_id"],
            gateway_transaction_id=row["gateway_transaction_id"],
            amount_minor=row["amount_minor"],
            refunded_minor=row["refunded_minor"],
            currency=row["currency"],
            method=row["method"],
            integration_style=row["integration_style"],
            status=row["status"],
            idempotency_key=row["idempotency_key"],
        )

    def list_stale_pending_payments(self, older_than: datetime) -> list[PaymentRecord]:
        cutoff = older_than.astimezone(timezone.utc).isoformat()
        rows = self.conn.execute(
            """
            SELECT * FROM payments
            WHERE status IN ('pending', 'processing') AND created_at <= ?
            ORDER BY created_at ASC
            """,
            (cutoff,),
        ).fetchall()
        return [
            PaymentRecord(
                id=r["id"],
                account_id=r["account_id"],
                user_id=r["user_id"],
                provider=r["provider"],
                order_id=r["order_id"],
                gateway_transaction_id=r["gateway_transaction_id"],
                amount_minor=r["amount_minor"],
                refunded_minor=r["refunded_minor"],
                currency=r["currency"],
                method=r["method"],
                integration_style=r["integration_style"],
                status=r["status"],
                idempotency_key=r["idempotency_key"],
            )
            for r in rows
        ]

    def apply_verified_refund(
        self,
        *,
        payment_id: str,
        gateway_refund_id: str,
        amount_minor: int,
        currency: str,
        reason: str,
        idempotency_key: str,
        actor_id: str,
    ) -> RefundRecord:
        now = datetime.now(timezone.utc).isoformat()
        try:
            self.conn.execute("BEGIN IMMEDIATE")
            existing = self.conn.execute(
                "SELECT * FROM refunds WHERE idempotency_key = ?", (idempotency_key,)
            ).fetchone()
            if existing:
                self.conn.commit()
                return RefundRecord(
                    id=existing["id"],
                    payment_id=existing["payment_id"],
                    order_id=existing["order_id"],
                    gateway_refund_id=existing["gateway_refund_id"],
                    amount_minor=int(existing["amount_minor"]),
                    currency=existing["currency"],
                    reason=existing["reason"],
                    status=existing["status"],
                    idempotency_key=existing["idempotency_key"],
                    actor_id=existing["actor_id"],
                )

            p_row = self.conn.execute("SELECT * FROM payments WHERE id = ?", (payment_id,)).fetchone()
            if not p_row:
                raise KeyError(f"Payment not found: {payment_id}")
            if p_row["status"] not in {"succeeded", "partially_refunded"}:
                raise ValueError(f"Payment {payment_id} cannot be refunded in status {p_row['status']}")

            remaining = int(p_row["amount_minor"]) - int(p_row["refunded_minor"])
            if amount_minor <= 0 or amount_minor > remaining:
                raise ValueError(f"Refund amount {amount_minor} exceeds remaining refundable {remaining}")

            acct_row = self.conn.execute(
                "SELECT * FROM accounts WHERE id = ?", (p_row["account_id"],)
            ).fetchone()
            if not acct_row or int(acct_row["balance_minor"]) < amount_minor:
                raise ValueError("Insufficient available account balance to reverse refund")

            refund_id = str(uuid.uuid4())
            new_refunded = int(p_row["refunded_minor"]) + amount_minor
            new_status = "refunded" if new_refunded >= int(p_row["amount_minor"]) else "partially_refunded"

            self.conn.execute(
                """
                INSERT INTO refunds (
                    id, payment_id, order_id, gateway_refund_id, amount_minor, currency,
                    reason, status, idempotency_key, actor_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'succeeded', ?, ?, ?, ?)
                """,
                (
                    refund_id,
                    payment_id,
                    p_row["order_id"],
                    gateway_refund_id,
                    amount_minor,
                    currency.upper(),
                    reason,
                    idempotency_key,
                    actor_id,
                    now,
                    now,
                ),
            )
            self.conn.execute(
                "UPDATE payments SET refunded_minor = ?, status = ?, updated_at = ? WHERE id = ?",
                (new_refunded, new_status, now, payment_id),
            )

            journal_id = str(uuid.uuid4())
            self.conn.execute(
                """
                INSERT INTO ledger_entries (
                    id, journal_id, account_id, system_account, direction,
                    amount_minor, currency, reference_type, reference_id, description, created_at
                ) VALUES (?, ?, ?, NULL, 'DEBIT', ?, ?, 'payment_refund', ?, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    journal_id,
                    p_row["account_id"],
                    amount_minor,
                    currency.upper(),
                    refund_id,
                    f"Reversing debit for refund on {p_row['order_id']}",
                    now,
                ),
            )
            self.conn.execute(
                """
                INSERT INTO ledger_entries (
                    id, journal_id, account_id, system_account, direction,
                    amount_minor, currency, reference_type, reference_id, description, created_at
                ) VALUES (?, ?, NULL, ?, 'CREDIT', ?, ?, 'payment_refund', ?, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    journal_id,
                    f"provider_clearing:{p_row['provider']}:{currency.upper()}",
                    amount_minor,
                    currency.upper(),
                    refund_id,
                    f"Provider clearing credit for refund on {p_row['order_id']}",
                    now,
                ),
            )
            self.conn.execute(
                "UPDATE accounts SET balance_minor = balance_minor - ? WHERE id = ?",
                (amount_minor, p_row["account_id"]),
            )
            self.conn.execute(
                """
                INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
                VALUES (?, ?, 'payment.refunded', 'payment', ?, NULL, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    actor_id,
                    payment_id,
                    json.dumps(
                        {
                            "refund_id": refund_id,
                            "gateway_refund_id": gateway_refund_id,
                            "amount_minor": amount_minor,
                            "currency": currency.upper(),
                            "reason": reason,
                        }
                    ),
                    now,
                ),
            )
            self.conn.commit()
            return RefundRecord(
                id=refund_id,
                payment_id=payment_id,
                order_id=p_row["order_id"],
                gateway_refund_id=gateway_refund_id,
                amount_minor=amount_minor,
                currency=currency.upper(),
                reason=reason,
                status="succeeded",
                idempotency_key=idempotency_key,
                actor_id=actor_id,
            )
        except Exception:
            self.conn.rollback()
            raise

    def open_dispute_and_freeze(
        self,
        *,
        payment_id: str,
        gateway_dispute_id: str,
        amount_minor: int,
        reason: str,
        source: str,
        actor_id: str,
    ) -> DisputeRecord:
        now = datetime.now(timezone.utc).isoformat()
        try:
            self.conn.execute("BEGIN IMMEDIATE")
            existing = self.conn.execute(
                "SELECT * FROM disputes WHERE payment_id = ? AND gateway_dispute_id = ?",
                (payment_id, gateway_dispute_id),
            ).fetchone()
            if existing:
                self.conn.commit()
                return DisputeRecord(
                    id=existing["id"],
                    payment_id=existing["payment_id"],
                    order_id=existing["order_id"],
                    account_id=existing["account_id"],
                    gateway_dispute_id=existing["gateway_dispute_id"],
                    amount_minor=int(existing["amount_minor"]),
                    currency=existing["currency"],
                    reason=existing["reason"],
                    source=existing["source"],
                    status=existing["status"],
                    flagged_for_admin=bool(existing["flagged_for_admin"]),
                )

            p_row = self.conn.execute("SELECT * FROM payments WHERE id = ?", (payment_id,)).fetchone()
            if not p_row:
                raise KeyError(f"Payment not found: {payment_id}")

            acct_row = self.conn.execute(
                "SELECT * FROM accounts WHERE id = ?", (p_row["account_id"],)
            ).fetchone()
            if not acct_row:
                raise KeyError(f"Account not found: {p_row['account_id']}")

            available = int(acct_row["balance_minor"])
            freeze_amount = min(amount_minor, available)
            dispute_id = str(uuid.uuid4())

            self.conn.execute(
                """
                INSERT INTO disputes (
                    id, payment_id, order_id, account_id, gateway_dispute_id,
                    amount_minor, currency, reason, source, status, flagged_for_admin, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'open', 1, ?)
                """,
                (
                    dispute_id,
                    payment_id,
                    p_row["order_id"],
                    p_row["account_id"],
                    gateway_dispute_id,
                    amount_minor,
                    p_row["currency"],
                    reason,
                    source,
                    now,
                ),
            )
            self.conn.execute(
                "UPDATE payments SET status = 'disputed', updated_at = ? WHERE id = ?",
                (now, payment_id),
            )
            if freeze_amount > 0:
                journal_id = str(uuid.uuid4())
                self.conn.execute(
                    """
                    UPDATE accounts
                    SET balance_minor = balance_minor - ?, frozen_minor = frozen_minor + ?
                    WHERE id = ?
                    """,
                    (freeze_amount, freeze_amount, p_row["account_id"]),
                )
                self.conn.execute(
                    """
                    INSERT INTO ledger_entries (
                        id, journal_id, account_id, system_account, direction,
                        amount_minor, currency, reference_type, reference_id, description, created_at
                    ) VALUES (?, ?, ?, NULL, 'DEBIT', ?, ?, 'dispute_hold', ?, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        journal_id,
                        p_row["account_id"],
                        freeze_amount,
                        p_row["currency"],
                        dispute_id,
                        f"Freeze funds for dispute {gateway_dispute_id}",
                        now,
                    ),
                )
                self.conn.execute(
                    """
                    INSERT INTO ledger_entries (
                        id, journal_id, account_id, system_account, direction,
                        amount_minor, currency, reference_type, reference_id, description, created_at
                    ) VALUES (?, ?, NULL, ?, 'CREDIT', ?, ?, 'dispute_hold', ?, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        journal_id,
                        f"dispute_reserve:{p_row['currency']}",
                        freeze_amount,
                        p_row["currency"],
                        dispute_id,
                        f"Dispute reserve hold for {p_row['order_id']}",
                        now,
                    ),
                )
            self.conn.execute(
                """
                INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
                VALUES (?, ?, 'payment.disputed', 'dispute', ?, NULL, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    actor_id,
                    dispute_id,
                    json.dumps(
                        {
                            "payment_id": payment_id,
                            "order_id": p_row["order_id"],
                            "amount_minor": amount_minor,
                            "frozen_minor": freeze_amount,
                            "source": source,
                            "reason": reason,
                        }
                    ),
                    now,
                ),
            )
            self.conn.commit()
            return DisputeRecord(
                id=dispute_id,
                payment_id=payment_id,
                order_id=p_row["order_id"],
                account_id=p_row["account_id"],
                gateway_dispute_id=gateway_dispute_id,
                amount_minor=amount_minor,
                currency=p_row["currency"],
                reason=reason,
                source=source,
                status="open",
                flagged_for_admin=True,
            )
        except Exception:
            self.conn.rollback()
            raise

    def list_flagged_disputes(self) -> list[DisputeRecord]:
        rows = self.conn.execute(
            "SELECT * FROM disputes WHERE flagged_for_admin = 1 ORDER BY created_at DESC"
        ).fetchall()
        return [
            DisputeRecord(
                id=r["id"],
                payment_id=r["payment_id"],
                order_id=r["order_id"],
                account_id=r["account_id"],
                gateway_dispute_id=r["gateway_dispute_id"],
                amount_minor=int(r["amount_minor"]),
                currency=r["currency"],
                reason=r["reason"],
                source=r["source"],
                status=r["status"],
                flagged_for_admin=bool(r["flagged_for_admin"]),
            )
            for r in rows
        ]

    def resolve_dispute(self, dispute_id: str, *, outcome: str, actor_id: str) -> DisputeRecord:
        if outcome not in {"won", "lost"}:
            raise ValueError("Dispute outcome must be 'won' or 'lost'")
        now = datetime.now(timezone.utc).isoformat()
        try:
            self.conn.execute("BEGIN IMMEDIATE")
            d_row = self.conn.execute("SELECT * FROM disputes WHERE id = ?", (dispute_id,)).fetchone()
            if not d_row:
                raise KeyError(f"Dispute not found: {dispute_id}")
            if d_row["status"] != "open":
                self.conn.commit()
                return DisputeRecord(
                    id=d_row["id"],
                    payment_id=d_row["payment_id"],
                    order_id=d_row["order_id"],
                    account_id=d_row["account_id"],
                    gateway_dispute_id=d_row["gateway_dispute_id"],
                    amount_minor=int(d_row["amount_minor"]),
                    currency=d_row["currency"],
                    reason=d_row["reason"],
                    source=d_row["source"],
                    status=d_row["status"],
                    flagged_for_admin=bool(d_row["flagged_for_admin"]),
                )

            acct_row = self.conn.execute("SELECT * FROM accounts WHERE id = ?", (d_row["account_id"],)).fetchone()
            release_amount = min(int(d_row["amount_minor"]), int(acct_row["frozen_minor"])) if acct_row else 0
            if release_amount > 0:
                journal_id = str(uuid.uuid4())
                if outcome == "won":
                    self.conn.execute(
                        "UPDATE accounts SET frozen_minor = frozen_minor - ?, balance_minor = balance_minor + ? WHERE id = ?",
                        (release_amount, release_amount, d_row["account_id"]),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, NULL, ?, 'DEBIT', ?, ?, 'dispute_release', ?, ?, ?)
                        """,
                        (
                            str(uuid.uuid4()),
                            journal_id,
                            f"dispute_reserve:{d_row['currency']}",
                            release_amount,
                            d_row["currency"],
                            dispute_id,
                            f"Release reserve for won dispute {d_row['gateway_dispute_id']}",
                            now,
                        ),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, ?, NULL, 'CREDIT', ?, ?, 'dispute_release', ?, ?, ?)
                        """,
                        (
                            str(uuid.uuid4()),
                            journal_id,
                            d_row["account_id"],
                            release_amount,
                            d_row["currency"],
                            dispute_id,
                            f"Unfreeze funds for won dispute {d_row['gateway_dispute_id']}",
                            now,
                        ),
                    )
                else:
                    self.conn.execute(
                        "UPDATE accounts SET frozen_minor = frozen_minor - ? WHERE id = ?",
                        (release_amount, d_row["account_id"]),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, NULL, ?, 'DEBIT', ?, ?, 'dispute_loss', ?, ?, ?)
                        """,
                        (
                            str(uuid.uuid4()),
                            journal_id,
                            f"dispute_reserve:{d_row['currency']}",
                            release_amount,
                            d_row["currency"],
                            dispute_id,
                            f"Forfeit dispute reserve for lost dispute {d_row['gateway_dispute_id']}",
                            now,
                        ),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, NULL, ?, 'CREDIT', ?, ?, 'dispute_loss', ?, ?, ?)
                        """,
                        (
                            str(uuid.uuid4()),
                            journal_id,
                            f"provider_clearing:chargeback:{d_row['currency']}",
                            release_amount,
                            d_row["currency"],
                            dispute_id,
                            f"Chargeback clearing credit for lost dispute {d_row['gateway_dispute_id']}",
                            now,
                        ),
                    )

            self.conn.execute(
                "UPDATE disputes SET status = ?, flagged_for_admin = 0, resolved_at = ? WHERE id = ?",
                (outcome, now, dispute_id),
            )
            if outcome == "won":
                self.conn.execute(
                    "UPDATE payments SET status = 'succeeded', updated_at = ? WHERE id = ?",
                    (now, d_row["payment_id"]),
                )
            self.conn.execute(
                """
                INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
                VALUES (?, ?, 'dispute.resolved', 'dispute', ?, NULL, ?, ?)
                """,
                (str(uuid.uuid4()), actor_id, dispute_id, json.dumps({"outcome": outcome}), now),
            )
            self.conn.commit()
            return DisputeRecord(
                id=d_row["id"],
                payment_id=d_row["payment_id"],
                order_id=d_row["order_id"],
                account_id=d_row["account_id"],
                gateway_dispute_id=d_row["gateway_dispute_id"],
                amount_minor=int(d_row["amount_minor"]),
                currency=d_row["currency"],
                reason=d_row["reason"],
                source=d_row["source"],
                status=outcome,
                flagged_for_admin=False,
            )
        except Exception:
            self.conn.rollback()
            raise

    def write_audit_log(
        self,
        *,
        actor_id: str,
        action: str,
        entity_type: str,
        entity_id: str,
        details_redacted: Mapping[str, Any],
        ip_address: str | None = None,
    ) -> None:
        safe_details = redact_payload(details_redacted)
        self.conn.execute(
            """
            INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                str(uuid.uuid4()),
                actor_id,
                action,
                entity_type,
                entity_id,
                ip_address,
                json.dumps(safe_details),
                datetime.now(timezone.utc).isoformat(),
            ),
        )
        self.conn.commit()


class PostgresBankingRepository(BankingRepository):
    """Production Supabase / PostgreSQL repository using SELECT ... FOR UPDATE transactions."""

    def __init__(self, database_url: str) -> None:
        self.database_url = database_url

    def _connect(self) -> Any:
        import psycopg  # type: ignore[import-not-found]
        from psycopg.rows import dict_row  # type: ignore[import-not-found]

        return psycopg.connect(self.database_url, row_factory=dict_row)

    def create_pending_payment(
        self,
        *,
        account_id: str,
        user_id: str,
        provider: str,
        order_id: str,
        amount_minor: int,
        currency: str,
        method: str,
        idempotency_key: str,
        integration_style: str = "hpp",
    ) -> PaymentRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO payments (
                    account_id, user_id, provider, order_id, amount_minor, currency,
                    method, integration_style, status, idempotency_key
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, 'pending', %s)
                RETURNING *
                """,
                (
                    account_id,
                    user_id,
                    provider,
                    order_id,
                    amount_minor,
                    currency.upper(),
                    method,
                    integration_style,
                    idempotency_key,
                ),
            )
            row = cur.fetchone()
            conn.commit()
            return PaymentRecord(
                id=str(row["id"]),
                account_id=str(row["account_id"]),
                user_id=str(row["user_id"]),
                provider=row["provider"],
                order_id=row["order_id"],
                gateway_transaction_id=row["gateway_transaction_id"],
                amount_minor=int(row["amount_minor"]),
                refunded_minor=int(row["refunded_minor"]),
                currency=row["currency"],
                method=row["method"],
                integration_style=row["integration_style"],
                status=row["status"],
                idempotency_key=row["idempotency_key"],
            )

    def get_payment_by_order_id(self, order_id: str) -> PaymentRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM payments WHERE order_id = %s", (order_id,))
            row = cur.fetchone()
            if not row:
                return None
            return PaymentRecord(
                id=str(row["id"]),
                account_id=str(row["account_id"]),
                user_id=str(row["user_id"]),
                provider=row["provider"],
                order_id=row["order_id"],
                gateway_transaction_id=row["gateway_transaction_id"],
                amount_minor=int(row["amount_minor"]),
                refunded_minor=int(row["refunded_minor"]),
                currency=row["currency"],
                method=row["method"],
                integration_style=row["integration_style"],
                status=row["status"],
                idempotency_key=row["idempotency_key"],
            )

    def get_account(self, account_id: str) -> AccountRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM accounts WHERE id = %s", (account_id,))
            row = cur.fetchone()
            if not row:
                return None
            return AccountRecord(
                id=str(row["id"]),
                user_id=str(row["user_id"]),
                currency=row["currency"],
                balance_minor=int(row["balance_minor"]),
                frozen_minor=int(row["frozen_minor"]),
                status=row["status"],
                iban=row.get("iban"),
            )

    def get_account_for_user(self, user_id: str, currency: str) -> AccountRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM accounts WHERE user_id = %s AND currency = %s",
                (user_id, currency.upper()),
            )
            row = cur.fetchone()
            if not row:
                return None
            return AccountRecord(
                id=str(row["id"]),
                user_id=str(row["user_id"]),
                currency=row["currency"],
                balance_minor=int(row["balance_minor"]),
                frozen_minor=int(row["frozen_minor"]),
                status=row["status"],
                iban=row.get("iban"),
            )

    def get_account_by_iban(self, iban: str) -> AccountRecord | None:
        clean = (iban or "").replace(" ", "").strip().upper()
        if not clean:
            return None
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM accounts WHERE UPPER(REPLACE(iban, ' ', '')) = %s",
                (clean,),
            )
            row = cur.fetchone()
            if not row:
                return None
            return AccountRecord(
                id=str(row["id"]),
                user_id=str(row["user_id"]),
                currency=row["currency"],
                balance_minor=int(row["balance_minor"]),
                frozen_minor=int(row["frozen_minor"]),
                status=row["status"],
                iban=row.get("iban"),
            )

    def get_idempotency_record(self, scope: str, idempotency_key: str) -> IdempotencyRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM idempotency_records WHERE scope = %s AND idempotency_key = %s",
                (scope, idempotency_key),
            )
            row = cur.fetchone()
            if not row:
                return None
            return IdempotencyRecord(
                scope=row["scope"],
                idempotency_key=row["idempotency_key"],
                request_hash=row["request_hash"],
                response_json=dict(row["response_json"]),
            )

    def save_idempotency_record(
        self,
        scope: str,
        idempotency_key: str,
        request_hash: str,
        response_json: Mapping[str, Any],
    ) -> None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO idempotency_records (scope, idempotency_key, request_hash, response_json)
                VALUES (%s, %s, %s, %s::jsonb)
                ON CONFLICT (scope, idempotency_key) DO NOTHING
                """,
                (scope, idempotency_key, request_hash, json.dumps(dict(response_json))),
            )
            conn.commit()

    def has_gp_event(self, event_key: str) -> bool:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT 1 FROM gp_events WHERE event_key = %s", (event_key,))
            return cur.fetchone() is not None

    def record_gp_event(
        self,
        *,
        event_key: str,
        order_id: str | None,
        gateway_transaction_id: str | None,
        channel: str,
        event_type: str,
        result_code: str | None,
        verified: bool,
        processing_status: str,
        raw_payload_redacted: Mapping[str, Any],
    ) -> bool:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO gp_events (
                    event_key, order_id, gateway_transaction_id, channel,
                    event_type, result_code, verified, processing_status,
                    raw_payload_redacted, processed_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s::jsonb,
                    CASE WHEN %s = 'processed' THEN NOW() ELSE NULL END)
                ON CONFLICT (event_key) DO NOTHING
                RETURNING id
                """,
                (
                    event_key,
                    order_id,
                    gateway_transaction_id,
                    channel,
                    event_type,
                    result_code,
                    verified,
                    processing_status,
                    json.dumps(dict(raw_payload_redacted)),
                    processing_status,
                ),
            )
            inserted = cur.fetchone() is not None
            conn.commit()
            return inserted

    def apply_verified_topup_result(
        self,
        *,
        order_id: str,
        gateway_transaction_id: str,
        result_status: str,
        failure_code: str | None = None,
        failure_message: str | None = None,
        event_key: str | None = None,
        raw_payload_redacted: Mapping[str, Any] | None = None,
    ) -> str:
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute(
                        "SELECT * FROM payments WHERE order_id = %s FOR UPDATE",
                        (order_id,),
                    )
                    row = cur.fetchone()
                    if not row:
                        raise KeyError(f"Payment not found for order_id={order_id}")

                    if row["status"] == "succeeded":
                        return "already_settled"

                    if result_status == "success":
                        cur.execute(
                            """
                            UPDATE payments
                            SET status = 'succeeded', gateway_transaction_id = %s, updated_at = NOW()
                            WHERE order_id = %s AND status IN ('pending', 'processing', 'requires_action')
                            """,
                            (gateway_transaction_id, order_id),
                        )
                        journal_id = str(uuid.uuid4())
                        amount_minor = int(row["amount_minor"])
                        currency = str(row["currency"])
                        account_id = str(row["account_id"])

                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, system_account, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'DEBIT', %s, %s, 'topup_settlement', %s, %s)
                            """,
                            (
                                journal_id,
                                f"provider_clearing:{row['provider']}:{currency}",
                                amount_minor,
                                currency,
                                order_id,
                                f"Top-up settlement debit from {row['provider']}",
                            ),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'CREDIT', %s, %s, 'topup_settlement', %s, %s)
                            """,
                            (
                                journal_id,
                                account_id,
                                amount_minor,
                                currency,
                                order_id,
                                f"Top-up credit via {row['provider']}",
                            ),
                        )
                        cur.execute(
                            "UPDATE accounts SET balance_minor = balance_minor + %s, updated_at = NOW() WHERE id = %s",
                            (amount_minor, account_id),
                        )
                        cur.execute(
                            """
                            INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, details_redacted)
                            VALUES ('system:webhook', 'payment.settled', 'payment', %s, %s::jsonb)
                            """,
                            (
                                str(row["id"]),
                                json.dumps(
                                    {
                                        "order_id": order_id,
                                        "gateway_transaction_id": gateway_transaction_id,
                                        "amount_minor": amount_minor,
                                        "currency": currency,
                                        "event_key": event_key,
                                    }
                                ),
                            ),
                        )
                        return "settled"

                    if result_status in {"failed", "requires_action", "disputed"}:
                        cur.execute(
                            """
                            UPDATE payments
                            SET status = %s, gateway_transaction_id = COALESCE(%s, gateway_transaction_id),
                                failure_code = %s, failure_message = %s, updated_at = NOW()
                            WHERE order_id = %s AND status IN ('pending', 'processing', 'requires_action')
                            """,
                            (
                                result_status,
                                gateway_transaction_id or None,
                                failure_code,
                                failure_message,
                                order_id,
                            ),
                        )
                        return result_status

                    return "ignored"

    def enqueue_dead_letter(
        self,
        *,
        event_key: str,
        channel: str,
        payload_redacted: Mapping[str, Any],
        error_message: str,
        max_retries: int = 5,
    ) -> DeadLetterRecord:
        now = datetime.now(timezone.utc)
        next_retry = now + timedelta(seconds=60)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO gp_dead_letter_events (
                    event_key, channel, payload_redacted, error_message, max_retries, next_retry_at
                ) VALUES (%s, %s, %s::jsonb, %s, %s, %s)
                RETURNING id
                """,
                (event_key, channel, json.dumps(dict(payload_redacted)), error_message[:500], max_retries, next_retry),
            )
            row = cur.fetchone()
            conn.commit()
            return DeadLetterRecord(
                id=str(row["id"]),
                event_key=event_key,
                channel=channel,
                payload_redacted=dict(payload_redacted),
                error_message=error_message[:500],
                retry_count=0,
                max_retries=max_retries,
                next_retry_at=next_retry,
                status="pending_retry",
            )

    def list_due_dead_letters(self, now: datetime | None = None) -> list[DeadLetterRecord]:
        cutoff = now or datetime.now(timezone.utc)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                SELECT * FROM gp_dead_letter_events
                WHERE status = 'pending_retry' AND next_retry_at <= %s
                ORDER BY next_retry_at ASC
                """,
                (cutoff,),
            )
            return [
                DeadLetterRecord(
                    id=str(r["id"]),
                    event_key=r["event_key"],
                    channel=r["channel"],
                    payload_redacted=r["payload_redacted"],
                    error_message=r["error_message"],
                    retry_count=int(r["retry_count"]),
                    max_retries=int(r["max_retries"]),
                    next_retry_at=r["next_retry_at"],
                    status=r["status"],
                )
                for r in cur.fetchall()
            ]

    def list_dead_letters(self, limit: int = 100) -> list[DeadLetterRecord]:
        safe_limit = max(1, min(int(limit), 500))
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                SELECT * FROM gp_dead_letter_events
                ORDER BY created_at DESC
                LIMIT %s
                """,
                (safe_limit,),
            )
            return [
                DeadLetterRecord(
                    id=str(r["id"]),
                    event_key=r["event_key"],
                    channel=r["channel"],
                    payload_redacted=r["payload_redacted"],
                    error_message=r["error_message"],
                    retry_count=int(r["retry_count"]),
                    max_retries=int(r["max_retries"]),
                    next_retry_at=r["next_retry_at"],
                    status=r["status"],
                )
                for r in cur.fetchall()
            ]

    def mark_dead_letter_retry(
        self,
        dlq_id: str,
        *,
        resolved: bool,
        error_message: str | None = None,
        now: datetime | None = None,
    ) -> DeadLetterRecord:
        current = now or datetime.now(timezone.utc)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM gp_dead_letter_events WHERE id = %s FOR UPDATE", (dlq_id,))
            row = cur.fetchone()
            if not row:
                raise KeyError(f"Dead-letter event not found: {dlq_id}")
            if resolved:
                cur.execute(
                    "UPDATE gp_dead_letter_events SET status = 'resolved', updated_at = NOW() WHERE id = %s",
                    (dlq_id,),
                )
                conn.commit()
                return DeadLetterRecord(
                    id=str(row["id"]),
                    event_key=row["event_key"],
                    channel=row["channel"],
                    payload_redacted=row["payload_redacted"],
                    error_message=row["error_message"],
                    retry_count=int(row["retry_count"]),
                    max_retries=int(row["max_retries"]),
                    next_retry_at=row["next_retry_at"],
                    status="resolved",
                )
            next_count = int(row["retry_count"]) + 1
            max_retries = int(row["max_retries"])
            if next_count >= max_retries:
                new_status = "exhausted"
                next_retry = current
            else:
                new_status = "pending_retry"
                next_retry = current + timedelta(seconds=60 * (2 ** next_count))
            updated_msg = (error_message or row["error_message"])[:500]
            cur.execute(
                """
                UPDATE gp_dead_letter_events
                SET retry_count = %s, next_retry_at = %s, status = %s, error_message = %s, updated_at = NOW()
                WHERE id = %s
                """,
                (next_count, next_retry, new_status, updated_msg, dlq_id),
            )
            conn.commit()
            return DeadLetterRecord(
                id=str(row["id"]),
                event_key=row["event_key"],
                channel=row["channel"],
                payload_redacted=row["payload_redacted"],
                error_message=updated_msg,
                retry_count=next_count,
                max_retries=max_retries,
                next_retry_at=next_retry,
                status=new_status,
            )

    def get_payment_by_id(self, payment_id: str) -> PaymentRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM payments WHERE id = %s", (payment_id,))
            row = cur.fetchone()
            if not row:
                return None
            return PaymentRecord(
                id=str(row["id"]),
                account_id=str(row["account_id"]),
                user_id=str(row["user_id"]),
                provider=row["provider"],
                order_id=row["order_id"],
                gateway_transaction_id=row["gateway_transaction_id"],
                amount_minor=int(row["amount_minor"]),
                refunded_minor=int(row["refunded_minor"]),
                currency=row["currency"],
                method=row["method"],
                integration_style=row["integration_style"],
                status=row["status"],
                idempotency_key=row["idempotency_key"],
            )

    def list_stale_pending_payments(self, older_than: datetime) -> list[PaymentRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                SELECT * FROM payments
                WHERE status IN ('pending', 'processing') AND created_at <= %s
                ORDER BY created_at ASC
                """,
                (older_than,),
            )
            return [
                PaymentRecord(
                    id=str(r["id"]),
                    account_id=str(r["account_id"]),
                    user_id=str(r["user_id"]),
                    provider=r["provider"],
                    order_id=r["order_id"],
                    gateway_transaction_id=r["gateway_transaction_id"],
                    amount_minor=int(r["amount_minor"]),
                    refunded_minor=int(r["refunded_minor"]),
                    currency=r["currency"],
                    method=r["method"],
                    integration_style=r["integration_style"],
                    status=r["status"],
                    idempotency_key=r["idempotency_key"],
                )
                for r in cur.fetchall()
            ]

    def apply_verified_refund(
        self,
        *,
        payment_id: str,
        gateway_refund_id: str,
        amount_minor: int,
        currency: str,
        reason: str,
        idempotency_key: str,
        actor_id: str,
    ) -> RefundRecord:
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SELECT * FROM refunds WHERE idempotency_key = %s", (idempotency_key,))
                    existing = cur.fetchone()
                    if existing:
                        return RefundRecord(
                            id=str(existing["id"]),
                            payment_id=str(existing["payment_id"]),
                            order_id=existing["order_id"],
                            gateway_refund_id=existing["gateway_refund_id"],
                            amount_minor=int(existing["amount_minor"]),
                            currency=existing["currency"],
                            reason=existing["reason"],
                            status=existing["status"],
                            idempotency_key=existing["idempotency_key"],
                            actor_id=existing["actor_id"],
                        )

                    cur.execute("SELECT * FROM payments WHERE id = %s FOR UPDATE", (payment_id,))
                    p_row = cur.fetchone()
                    if not p_row:
                        raise KeyError(f"Payment not found: {payment_id}")
                    if p_row["status"] not in {"succeeded", "partially_refunded"}:
                        raise ValueError(f"Payment {payment_id} cannot be refunded in status {p_row['status']}")

                    remaining = int(p_row["amount_minor"]) - int(p_row["refunded_minor"])
                    if amount_minor <= 0 or amount_minor > remaining:
                        raise ValueError(f"Refund amount {amount_minor} exceeds remaining {remaining}")

                    cur.execute("SELECT * FROM accounts WHERE id = %s FOR UPDATE", (p_row["account_id"],))
                    acct = cur.fetchone()
                    if not acct or int(acct["balance_minor"]) < amount_minor:
                        raise ValueError("Insufficient balance to reverse refund")

                    new_refunded = int(p_row["refunded_minor"]) + amount_minor
                    new_status = "refunded" if new_refunded >= int(p_row["amount_minor"]) else "partially_refunded"
                    cur.execute(
                        """
                        INSERT INTO refunds (
                            payment_id, order_id, gateway_refund_id, amount_minor, currency,
                            reason, status, idempotency_key, actor_id
                        ) VALUES (%s, %s, %s, %s, %s, %s, 'succeeded', %s, %s)
                        RETURNING id
                        """,
                        (
                            payment_id,
                            p_row["order_id"],
                            gateway_refund_id,
                            amount_minor,
                            currency.upper(),
                            reason,
                            idempotency_key,
                            actor_id,
                        ),
                    )
                    refund_id = str(cur.fetchone()["id"])
                    cur.execute(
                        "UPDATE payments SET refunded_minor = %s, status = %s, updated_at = NOW() WHERE id = %s",
                        (new_refunded, new_status, payment_id),
                    )
                    journal_id = str(uuid.uuid4())
                    cur.execute(
                        """
                        INSERT INTO ledger_entries (
                            journal_id, account_id, direction, amount_minor, currency,
                            reference_type, reference_id, description
                        ) VALUES (%s, %s, 'DEBIT', %s, %s, 'payment_refund', %s, %s)
                        """,
                        (
                            journal_id,
                            p_row["account_id"],
                            amount_minor,
                            currency.upper(),
                            refund_id,
                            f"Reversing debit for refund on {p_row['order_id']}",
                        ),
                    )
                    cur.execute(
                        """
                        INSERT INTO ledger_entries (
                            journal_id, system_account, direction, amount_minor, currency,
                            reference_type, reference_id, description
                        ) VALUES (%s, %s, 'CREDIT', %s, %s, 'payment_refund', %s, %s)
                        """,
                        (
                            journal_id,
                            f"provider_clearing:{p_row['provider']}:{currency.upper()}",
                            amount_minor,
                            currency.upper(),
                            refund_id,
                            f"Provider clearing credit for refund on {p_row['order_id']}",
                        ),
                    )
                    cur.execute(
                        "UPDATE accounts SET balance_minor = balance_minor - %s, updated_at = NOW() WHERE id = %s",
                        (amount_minor, p_row["account_id"]),
                    )
                    cur.execute(
                        """
                        INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, details_redacted)
                        VALUES (%s, 'payment.refunded', 'payment', %s, %s::jsonb)
                        """,
                        (
                            actor_id,
                            payment_id,
                            json.dumps(
                                {
                                    "refund_id": refund_id,
                                    "gateway_refund_id": gateway_refund_id,
                                    "amount_minor": amount_minor,
                                    "currency": currency.upper(),
                                    "reason": reason,
                                }
                            ),
                        ),
                    )
                    return RefundRecord(
                        id=refund_id,
                        payment_id=payment_id,
                        order_id=p_row["order_id"],
                        gateway_refund_id=gateway_refund_id,
                        amount_minor=amount_minor,
                        currency=currency.upper(),
                        reason=reason,
                        status="succeeded",
                        idempotency_key=idempotency_key,
                        actor_id=actor_id,
                    )

    def open_dispute_and_freeze(
        self,
        *,
        payment_id: str,
        gateway_dispute_id: str,
        amount_minor: int,
        reason: str,
        source: str,
        actor_id: str,
    ) -> DisputeRecord:
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute(
                        "SELECT * FROM disputes WHERE payment_id = %s AND gateway_dispute_id = %s",
                        (payment_id, gateway_dispute_id),
                    )
                    existing = cur.fetchone()
                    if existing:
                        return DisputeRecord(
                            id=str(existing["id"]),
                            payment_id=str(existing["payment_id"]),
                            order_id=existing["order_id"],
                            account_id=str(existing["account_id"]),
                            gateway_dispute_id=existing["gateway_dispute_id"],
                            amount_minor=int(existing["amount_minor"]),
                            currency=existing["currency"],
                            reason=existing["reason"],
                            source=existing["source"],
                            status=existing["status"],
                            flagged_for_admin=bool(existing["flagged_for_admin"]),
                        )

                    cur.execute("SELECT * FROM payments WHERE id = %s FOR UPDATE", (payment_id,))
                    p_row = cur.fetchone()
                    if not p_row:
                        raise KeyError(f"Payment not found: {payment_id}")

                    cur.execute("SELECT * FROM accounts WHERE id = %s FOR UPDATE", (p_row["account_id"],))
                    acct = cur.fetchone()
                    if not acct:
                        raise KeyError(f"Account not found: {p_row['account_id']}")

                    freeze_amount = min(amount_minor, int(acct["balance_minor"]))
                    cur.execute(
                        """
                        INSERT INTO disputes (
                            payment_id, order_id, account_id, gateway_dispute_id,
                            amount_minor, currency, reason, source
                        ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s)
                        RETURNING id
                        """,
                        (
                            payment_id,
                            p_row["order_id"],
                            p_row["account_id"],
                            gateway_dispute_id,
                            amount_minor,
                            p_row["currency"],
                            reason,
                            source,
                        ),
                    )
                    dispute_id = str(cur.fetchone()["id"])
                    cur.execute(
                        "UPDATE payments SET status = 'disputed', updated_at = NOW() WHERE id = %s",
                        (payment_id,),
                    )
                    if freeze_amount > 0:
                        journal_id = str(uuid.uuid4())
                        cur.execute(
                            """
                            UPDATE accounts
                            SET balance_minor = balance_minor - %s, frozen_minor = frozen_minor + %s, updated_at = NOW()
                            WHERE id = %s
                            """,
                            (freeze_amount, freeze_amount, p_row["account_id"]),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'DEBIT', %s, %s, 'dispute_hold', %s, %s)
                            """,
                            (
                                journal_id,
                                p_row["account_id"],
                                freeze_amount,
                                p_row["currency"],
                                dispute_id,
                                f"Freeze funds for dispute {gateway_dispute_id}",
                            ),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, system_account, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'CREDIT', %s, %s, 'dispute_hold', %s, %s)
                            """,
                            (
                                journal_id,
                                f"dispute_reserve:{p_row['currency']}",
                                freeze_amount,
                                p_row["currency"],
                                dispute_id,
                                f"Dispute reserve hold for {p_row['order_id']}",
                            ),
                        )
                    cur.execute(
                        """
                        INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, details_redacted)
                        VALUES (%s, 'payment.disputed', 'dispute', %s, %s::jsonb)
                        """,
                        (
                            actor_id,
                            dispute_id,
                            json.dumps(
                                {
                                    "payment_id": payment_id,
                                    "order_id": p_row["order_id"],
                                    "amount_minor": amount_minor,
                                    "frozen_minor": freeze_amount,
                                    "source": source,
                                    "reason": reason,
                                }
                            ),
                        ),
                    )
                    return DisputeRecord(
                        id=dispute_id,
                        payment_id=payment_id,
                        order_id=p_row["order_id"],
                        account_id=str(p_row["account_id"]),
                        gateway_dispute_id=gateway_dispute_id,
                        amount_minor=amount_minor,
                        currency=p_row["currency"],
                        reason=reason,
                        source=source,
                        status="open",
                        flagged_for_admin=True,
                    )

    def list_flagged_disputes(self) -> list[DisputeRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM disputes WHERE flagged_for_admin = TRUE ORDER BY created_at DESC")
            return [
                DisputeRecord(
                    id=str(r["id"]),
                    payment_id=str(r["payment_id"]),
                    order_id=r["order_id"],
                    account_id=str(r["account_id"]),
                    gateway_dispute_id=r["gateway_dispute_id"],
                    amount_minor=int(r["amount_minor"]),
                    currency=r["currency"],
                    reason=r["reason"],
                    source=r["source"],
                    status=r["status"],
                    flagged_for_admin=bool(r["flagged_for_admin"]),
                )
                for r in cur.fetchall()
            ]

    def resolve_dispute(self, dispute_id: str, *, outcome: str, actor_id: str) -> DisputeRecord:
        if outcome not in {"won", "lost"}:
            raise ValueError("Dispute outcome must be 'won' or 'lost'")
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SELECT * FROM disputes WHERE id = %s FOR UPDATE", (dispute_id,))
                    d_row = cur.fetchone()
                    if not d_row:
                        raise KeyError(f"Dispute not found: {dispute_id}")
                    if d_row["status"] != "open":
                        return DisputeRecord(
                            id=str(d_row["id"]),
                            payment_id=str(d_row["payment_id"]),
                            order_id=d_row["order_id"],
                            account_id=str(d_row["account_id"]),
                            gateway_dispute_id=d_row["gateway_dispute_id"],
                            amount_minor=int(d_row["amount_minor"]),
                            currency=d_row["currency"],
                            reason=d_row["reason"],
                            source=d_row["source"],
                            status=d_row["status"],
                            flagged_for_admin=bool(d_row["flagged_for_admin"]),
                        )
                    cur.execute("SELECT * FROM accounts WHERE id = %s FOR UPDATE", (d_row["account_id"],))
                    acct = cur.fetchone()
                    release_amount = min(int(d_row["amount_minor"]), int(acct["frozen_minor"])) if acct else 0
                    if release_amount > 0:
                        journal_id = str(uuid.uuid4())
                        if outcome == "won":
                            cur.execute(
                                "UPDATE accounts SET frozen_minor = frozen_minor - %s, balance_minor = balance_minor + %s WHERE id = %s",
                                (release_amount, release_amount, d_row["account_id"]),
                            )
                            cur.execute(
                                """
                                INSERT INTO ledger_entries (
                                    journal_id, system_account, direction, amount_minor, currency,
                                    reference_type, reference_id, description
                                ) VALUES (%s, %s, 'DEBIT', %s, %s, 'dispute_release', %s, %s)
                                """,
                                (
                                    journal_id,
                                    f"dispute_reserve:{d_row['currency']}",
                                    release_amount,
                                    d_row["currency"],
                                    dispute_id,
                                    f"Release reserve for won dispute {d_row['gateway_dispute_id']}",
                                ),
                            )
                            cur.execute(
                                """
                                INSERT INTO ledger_entries (
                                    journal_id, account_id, direction, amount_minor, currency,
                                    reference_type, reference_id, description
                                ) VALUES (%s, %s, 'CREDIT', %s, %s, 'dispute_release', %s, %s)
                                """,
                                (
                                    journal_id,
                                    d_row["account_id"],
                                    release_amount,
                                    d_row["currency"],
                                    dispute_id,
                                    f"Unfreeze funds for won dispute {d_row['gateway_dispute_id']}",
                                ),
                            )
                        else:
                            cur.execute(
                                "UPDATE accounts SET frozen_minor = frozen_minor - %s WHERE id = %s",
                                (release_amount, d_row["account_id"]),
                            )
                            cur.execute(
                                """
                                INSERT INTO ledger_entries (
                                    journal_id, system_account, direction, amount_minor, currency,
                                    reference_type, reference_id, description
                                ) VALUES (%s, %s, 'DEBIT', %s, %s, 'dispute_loss', %s, %s)
                                """,
                                (
                                    journal_id,
                                    f"dispute_reserve:{d_row['currency']}",
                                    release_amount,
                                    d_row["currency"],
                                    dispute_id,
                                    f"Forfeit dispute reserve for lost dispute {d_row['gateway_dispute_id']}",
                                ),
                            )
                            cur.execute(
                                """
                                INSERT INTO ledger_entries (
                                    journal_id, system_account, direction, amount_minor, currency,
                                    reference_type, reference_id, description
                                ) VALUES (%s, %s, 'CREDIT', %s, %s, 'dispute_loss', %s, %s)
                                """,
                                (
                                    journal_id,
                                    f"provider_clearing:chargeback:{d_row['currency']}",
                                    release_amount,
                                    d_row["currency"],
                                    dispute_id,
                                    f"Chargeback clearing credit for lost dispute {d_row['gateway_dispute_id']}",
                                ),
                            )
                    cur.execute(
                        "UPDATE disputes SET status = %s, flagged_for_admin = FALSE, resolved_at = NOW() WHERE id = %s",
                        (outcome, dispute_id),
                    )
                    if outcome == "won":
                        cur.execute(
                            "UPDATE payments SET status = 'succeeded', updated_at = NOW() WHERE id = %s",
                            (d_row["payment_id"],),
                        )
                    cur.execute(
                        """
                        INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, details_redacted)
                        VALUES (%s, 'dispute.resolved', 'dispute', %s, %s::jsonb)
                        """,
                        (actor_id, dispute_id, json.dumps({"outcome": outcome})),
                    )
                    return DisputeRecord(
                        id=str(d_row["id"]),
                        payment_id=str(d_row["payment_id"]),
                        order_id=d_row["order_id"],
                        account_id=str(d_row["account_id"]),
                        gateway_dispute_id=d_row["gateway_dispute_id"],
                        amount_minor=int(d_row["amount_minor"]),
                        currency=d_row["currency"],
                        reason=d_row["reason"],
                        source=d_row["source"],
                        status=outcome,
                        flagged_for_admin=False,
                    )

    def write_audit_log(
        self,
        *,
        actor_id: str,
        action: str,
        entity_type: str,
        entity_id: str,
        details_redacted: Mapping[str, Any],
        ip_address: str | None = None,
    ) -> None:
        safe_details = redact_payload(details_redacted)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, ip_address, details_redacted)
                VALUES (%s, %s, %s, %s, %s, %s::jsonb)
                """,
                (actor_id, action, entity_type, entity_id, ip_address, json.dumps(safe_details)),
            )
            conn.commit()

    def list_audit_logs(self, limit: int | None = None) -> list[dict[str, Any]]:
        with self._connect() as conn, conn.cursor() as cur:
            if limit is not None:
                safe_limit = max(1, min(int(limit), 500))
                cur.execute(
                    "SELECT * FROM audit_logs ORDER BY created_at DESC LIMIT %s",
                    (safe_limit,),
                )
            else:
                cur.execute("SELECT * FROM audit_logs ORDER BY created_at ASC")
            rows = cur.fetchall()
            return [
                {
                    **dict(r),
                    "id": str(r["id"]),
                    "created_at": r["created_at"].isoformat() if hasattr(r["created_at"], "isoformat") else r["created_at"],
                }
                for r in rows
            ]
