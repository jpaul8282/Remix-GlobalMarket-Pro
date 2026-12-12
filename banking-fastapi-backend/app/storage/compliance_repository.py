from __future__ import annotations

import json
import sqlite3
import uuid
from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any


@dataclass(frozen=True)
class FlaggedTransactionRecord:
    id: str
    transfer_id: str | None
    payment_id: str | None
    user_id: str
    account_id: str | None
    rule: str
    severity: str
    amount_minor: int
    currency: str
    details_json: dict[str, Any]
    status: str
    created_at: datetime
    reviewed_by: str | None = None
    reviewed_at: datetime | None = None
    resolution_note: str = ""


def _dt(val: Any) -> datetime:
    if isinstance(val, datetime):
        return val if val.tzinfo else val.replace(tzinfo=timezone.utc)
    dt = datetime.fromisoformat(str(val))
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def _opt_dt(val: Any) -> datetime | None:
    if not val:
        return None
    return _dt(val)


class ComplianceRepository(ABC):
    """Repository for AML/fraud flagged transactions and rolling velocity queries."""

    @abstractmethod
    def record_flagged_transaction(
        self,
        *,
        transfer_id: str | None,
        payment_id: str | None,
        user_id: str,
        account_id: str | None,
        rule: str,
        severity: str,
        amount_minor: int,
        currency: str,
        details_json: dict[str, Any],
        created_at: datetime,
    ) -> FlaggedTransactionRecord: ...

    @abstractmethod
    def list_flagged_transactions(self, *, status: str | None = None) -> list[FlaggedTransactionRecord]: ...

    @abstractmethod
    def resolve_flagged_transaction(
        self,
        flag_id: str,
        *,
        status: str,
        actor_id: str,
        resolution_note: str = "",
        reviewed_at: datetime | None = None,
    ) -> FlaggedTransactionRecord: ...

    @abstractmethod
    def count_user_transfers_since(self, user_id: str, since: datetime) -> int: ...


class SqliteComplianceRepository(ComplianceRepository):
    """SQLite compliance repository sharing connection with SqliteBankingRepository."""

    def __init__(self, conn: sqlite3.Connection | None = None) -> None:
        self.conn = conn or sqlite3.connect(":memory:", check_same_thread=False)
        self.conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        self.conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS flagged_transactions (
                id TEXT PRIMARY KEY,
                transfer_id TEXT,
                payment_id TEXT,
                user_id TEXT NOT NULL,
                account_id TEXT,
                rule TEXT NOT NULL,
                severity TEXT NOT NULL DEFAULT 'medium',
                amount_minor INTEGER NOT NULL,
                currency TEXT NOT NULL,
                details_json TEXT NOT NULL DEFAULT '{}',
                status TEXT NOT NULL DEFAULT 'open',
                created_at TEXT NOT NULL,
                reviewed_by TEXT,
                reviewed_at TEXT,
                resolution_note TEXT NOT NULL DEFAULT '',
                UNIQUE (transfer_id, rule),
                UNIQUE (payment_id, rule)
            );
            """
        )
        self.conn.commit()

    def _row_to_record(self, r: sqlite3.Row) -> FlaggedTransactionRecord:
        keys = set(r.keys())
        return FlaggedTransactionRecord(
            id=r["id"],
            transfer_id=r["transfer_id"],
            payment_id=r["payment_id"],
            user_id=r["user_id"],
            account_id=r["account_id"],
            rule=r["rule"],
            severity=r["severity"],
            amount_minor=int(r["amount_minor"]),
            currency=r["currency"],
            details_json=json.loads(r["details_json"] or "{}"),
            status=r["status"],
            created_at=_dt(r["created_at"]),
            reviewed_by=r["reviewed_by"] if "reviewed_by" in keys else None,
            reviewed_at=_opt_dt(r["reviewed_at"]) if "reviewed_at" in keys else None,
            resolution_note=str(r["resolution_note"] or "") if "resolution_note" in keys else "",
        )

    def record_flagged_transaction(
        self,
        *,
        transfer_id: str | None,
        payment_id: str | None,
        user_id: str,
        account_id: str | None,
        rule: str,
        severity: str,
        amount_minor: int,
        currency: str,
        details_json: dict[str, Any],
        created_at: datetime,
    ) -> FlaggedTransactionRecord:
        if transfer_id is not None:
            existing = self.conn.execute(
                "SELECT * FROM flagged_transactions WHERE transfer_id = ? AND rule = ?",
                (transfer_id, rule),
            ).fetchone()
            if existing:
                return self._row_to_record(existing)
        if payment_id is not None:
            existing = self.conn.execute(
                "SELECT * FROM flagged_transactions WHERE payment_id = ? AND rule = ?",
                (payment_id, rule),
            ).fetchone()
            if existing:
                return self._row_to_record(existing)

        fid = str(uuid.uuid4())
        ts = created_at.astimezone(timezone.utc).isoformat()
        self.conn.execute(
            """
            INSERT INTO flagged_transactions (
                id, transfer_id, payment_id, user_id, account_id,
                rule, severity, amount_minor, currency, details_json, status, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'open', ?)
            """,
            (
                fid,
                transfer_id,
                payment_id,
                user_id,
                account_id,
                rule,
                severity,
                amount_minor,
                currency.upper(),
                json.dumps(details_json),
                ts,
            ),
        )
        self.conn.commit()
        row = self.conn.execute("SELECT * FROM flagged_transactions WHERE id = ?", (fid,)).fetchone()
        assert row is not None
        return self._row_to_record(row)

    def list_flagged_transactions(self, *, status: str | None = None) -> list[FlaggedTransactionRecord]:
        if status:
            rows = self.conn.execute(
                "SELECT * FROM flagged_transactions WHERE status = ? ORDER BY created_at DESC",
                (status,),
            ).fetchall()
        else:
            rows = self.conn.execute(
                "SELECT * FROM flagged_transactions ORDER BY created_at DESC"
            ).fetchall()
        return [self._row_to_record(r) for r in rows]

    def resolve_flagged_transaction(
        self,
        flag_id: str,
        *,
        status: str,
        actor_id: str,
        resolution_note: str = "",
        reviewed_at: datetime | None = None,
    ) -> FlaggedTransactionRecord:
        ts = (reviewed_at or datetime.now(timezone.utc)).astimezone(timezone.utc).isoformat()
        cur = self.conn.execute(
            """
            UPDATE flagged_transactions
            SET status = ?, reviewed_by = ?, reviewed_at = ?, resolution_note = ?
            WHERE id = ?
            """,
            (status, actor_id, ts, resolution_note, flag_id),
        )
        if cur.rowcount == 0:
            raise KeyError(f"Flagged transaction not found: {flag_id}")
        self.conn.commit()
        row = self.conn.execute("SELECT * FROM flagged_transactions WHERE id = ?", (flag_id,)).fetchone()
        assert row is not None
        return self._row_to_record(row)

    def count_user_transfers_since(self, user_id: str, since: datetime) -> int:
        row = self.conn.execute(
            "SELECT COUNT(*) AS cnt FROM transfers WHERE user_id = ? AND created_at >= ?",
            (user_id, since.astimezone(timezone.utc).isoformat()),
        ).fetchone()
        return int(row["cnt"]) if row else 0


class PostgresComplianceRepository(ComplianceRepository):
    """Supabase/PostgreSQL compliance repository."""

    def __init__(self, database_url: str) -> None:
        self.database_url = database_url

    def _connect(self) -> Any:
        import psycopg  # type: ignore[import-not-found]
        from psycopg.rows import dict_row  # type: ignore[import-not-found]

        return psycopg.connect(self.database_url, row_factory=dict_row)

    def _row_to_record(self, r: dict[str, Any]) -> FlaggedTransactionRecord:
        details = r["details_json"]
        if isinstance(details, str):
            details = json.loads(details)
        return FlaggedTransactionRecord(
            id=str(r["id"]),
            transfer_id=str(r["transfer_id"]) if r["transfer_id"] else None,
            payment_id=str(r["payment_id"]) if r["payment_id"] else None,
            user_id=str(r["user_id"]),
            account_id=str(r["account_id"]) if r["account_id"] else None,
            rule=r["rule"],
            severity=r["severity"],
            amount_minor=int(r["amount_minor"]),
            currency=r["currency"],
            details_json=dict(details or {}),
            status=r["status"],
            created_at=_dt(r["created_at"]),
            reviewed_by=str(r["reviewed_by"]) if r.get("reviewed_by") else None,
            reviewed_at=_opt_dt(r.get("reviewed_at")),
            resolution_note=str(r.get("resolution_note") or ""),
        )

    def record_flagged_transaction(
        self,
        *,
        transfer_id: str | None,
        payment_id: str | None,
        user_id: str,
        account_id: str | None,
        rule: str,
        severity: str,
        amount_minor: int,
        currency: str,
        details_json: dict[str, Any],
        created_at: datetime,
    ) -> FlaggedTransactionRecord:
        with self._connect() as conn, conn.cursor() as cur:
            if transfer_id is not None:
                cur.execute(
                    "SELECT * FROM flagged_transactions WHERE transfer_id = %s AND rule = %s",
                    (transfer_id, rule),
                )
                existing = cur.fetchone()
                if existing:
                    return self._row_to_record(existing)
            if payment_id is not None:
                cur.execute(
                    "SELECT * FROM flagged_transactions WHERE payment_id = %s AND rule = %s",
                    (payment_id, rule),
                )
                existing = cur.fetchone()
                if existing:
                    return self._row_to_record(existing)
            cur.execute(
                """
                INSERT INTO flagged_transactions (
                    transfer_id, payment_id, user_id, account_id,
                    rule, severity, amount_minor, currency, details_json, status, created_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s::jsonb, 'open', %s)
                RETURNING *
                """,
                (
                    transfer_id,
                    payment_id,
                    user_id,
                    account_id,
                    rule,
                    severity,
                    amount_minor,
                    currency.upper(),
                    json.dumps(details_json),
                    created_at,
                ),
            )
            r = cur.fetchone()
            conn.commit()
            return self._row_to_record(r)

    def list_flagged_transactions(self, *, status: str | None = None) -> list[FlaggedTransactionRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            if status:
                cur.execute(
                    "SELECT * FROM flagged_transactions WHERE status = %s ORDER BY created_at DESC",
                    (status,),
                )
            else:
                cur.execute("SELECT * FROM flagged_transactions ORDER BY created_at DESC")
            return [self._row_to_record(r) for r in cur.fetchall()]

    def resolve_flagged_transaction(
        self,
        flag_id: str,
        *,
        status: str,
        actor_id: str,
        resolution_note: str = "",
        reviewed_at: datetime | None = None,
    ) -> FlaggedTransactionRecord:
        ts = (reviewed_at or datetime.now(timezone.utc)).astimezone(timezone.utc)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                UPDATE flagged_transactions
                SET status = %s, reviewed_by = %s, reviewed_at = %s, resolution_note = %s
                WHERE id = %s
                RETURNING *
                """,
                (status, actor_id, ts, resolution_note, flag_id),
            )
            row = cur.fetchone()
            if not row:
                raise KeyError(f"Flagged transaction not found: {flag_id}")
            conn.commit()
            return self._row_to_record(row)

    def count_user_transfers_since(self, user_id: str, since: datetime) -> int:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT COUNT(*) AS cnt FROM transfers WHERE user_id = %s AND created_at >= %s",
                (user_id, since),
            )
            row = cur.fetchone()
            return int(row["cnt"]) if row else 0
