from __future__ import annotations

import json
import sqlite3
import threading
import uuid
from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any


class TransferIdempotencyConflictError(ValueError):
    """Raised when an Idempotency-Key is reused for different transfer parameters."""


@dataclass(frozen=True)
class FxQuoteRecord:
    id: str
    user_id: str
    source_currency: str
    target_currency: str
    source_amount_minor: int
    target_amount_minor: int
    mid_rate: str
    margin_bps: int
    effective_rate: str
    status: str  # "quoted" | "consumed" | "expired"
    expires_at: datetime
    created_at: datetime


@dataclass(frozen=True)
class TransferRecord:
    id: str
    user_id: str
    source_account_id: str
    target_account_id: str
    source_currency: str
    target_currency: str
    source_amount_minor: int
    target_amount_minor: int
    fx_quote_id: str | None
    fx_rate: str | None
    fx_margin_bps: int | None
    quote_expires_at: datetime | None
    idempotency_key: str
    status: str
    created_at: datetime


def _dt(val: Any) -> datetime:
    if isinstance(val, datetime):
        return val if val.tzinfo else val.replace(tzinfo=timezone.utc)
    dt = datetime.fromisoformat(str(val))
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def _opt_dt(val: Any) -> datetime | None:
    if val is None or val == "":
        return None
    return _dt(val)


class FxRepository(ABC):
    """Repository for explicit FX quotes and atomic multi-currency transfers."""

    @abstractmethod
    def create_quote(
        self,
        *,
        user_id: str,
        source_currency: str,
        target_currency: str,
        source_amount_minor: int,
        target_amount_minor: int,
        mid_rate: str,
        margin_bps: int,
        effective_rate: str,
        expires_at: datetime,
        created_at: datetime,
    ) -> FxQuoteRecord: ...

    @abstractmethod
    def get_quote(self, quote_id: str) -> FxQuoteRecord | None: ...

    @abstractmethod
    def get_transfer_by_idempotency(self, idempotency_key: str) -> TransferRecord | None: ...

    @abstractmethod
    def execute_transfer(
        self,
        *,
        user_id: str,
        source_account_id: str,
        target_account_id: str,
        source_amount_minor: int,
        quote_id: str | None,
        idempotency_key: str,
        now: datetime,
    ) -> TransferRecord: ...


class SqliteFxRepository(FxRepository):
    """SQLite transactional FX repository sharing connection with SqliteBankingRepository."""

    def __init__(self, conn: sqlite3.Connection | None = None) -> None:
        self.conn = conn or sqlite3.connect(":memory:", check_same_thread=False)
        self.conn.row_factory = sqlite3.Row
        self._tx_lock = threading.RLock()
        self._init_schema()

    def _init_schema(self) -> None:
        self.conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS fx_quotes (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                source_currency TEXT NOT NULL,
                target_currency TEXT NOT NULL,
                source_amount_minor INTEGER NOT NULL,
                target_amount_minor INTEGER NOT NULL,
                mid_rate TEXT NOT NULL,
                margin_bps INTEGER NOT NULL,
                effective_rate TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'quoted',
                expires_at TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS transfers (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                source_account_id TEXT NOT NULL,
                target_account_id TEXT NOT NULL,
                source_currency TEXT NOT NULL,
                target_currency TEXT NOT NULL,
                source_amount_minor INTEGER NOT NULL,
                target_amount_minor INTEGER NOT NULL,
                fx_quote_id TEXT REFERENCES fx_quotes(id),
                fx_rate TEXT,
                fx_margin_bps INTEGER,
                quote_expires_at TEXT,
                idempotency_key TEXT NOT NULL UNIQUE,
                status TEXT NOT NULL DEFAULT 'settled',
                created_at TEXT NOT NULL
            );
            """
        )
        self.conn.commit()

    def _row_to_quote(self, r: sqlite3.Row) -> FxQuoteRecord:
        return FxQuoteRecord(
            id=r["id"],
            user_id=r["user_id"],
            source_currency=r["source_currency"],
            target_currency=r["target_currency"],
            source_amount_minor=int(r["source_amount_minor"]),
            target_amount_minor=int(r["target_amount_minor"]),
            mid_rate=str(r["mid_rate"]),
            margin_bps=int(r["margin_bps"]),
            effective_rate=str(r["effective_rate"]),
            status=r["status"],
            expires_at=_dt(r["expires_at"]),
            created_at=_dt(r["created_at"]),
        )

    def _row_to_transfer(self, r: sqlite3.Row) -> TransferRecord:
        return TransferRecord(
            id=r["id"],
            user_id=r["user_id"],
            source_account_id=r["source_account_id"],
            target_account_id=r["target_account_id"],
            source_currency=r["source_currency"],
            target_currency=r["target_currency"],
            source_amount_minor=int(r["source_amount_minor"]),
            target_amount_minor=int(r["target_amount_minor"]),
            fx_quote_id=r["fx_quote_id"],
            fx_rate=r["fx_rate"],
            fx_margin_bps=int(r["fx_margin_bps"]) if r["fx_margin_bps"] is not None else None,
            quote_expires_at=_opt_dt(r["quote_expires_at"]),
            idempotency_key=r["idempotency_key"],
            status=r["status"],
            created_at=_dt(r["created_at"]),
        )

    def create_quote(
        self,
        *,
        user_id: str,
        source_currency: str,
        target_currency: str,
        source_amount_minor: int,
        target_amount_minor: int,
        mid_rate: str,
        margin_bps: int,
        effective_rate: str,
        expires_at: datetime,
        created_at: datetime,
    ) -> FxQuoteRecord:
        qid = str(uuid.uuid4())
        self.conn.execute(
            """
            INSERT INTO fx_quotes (
                id, user_id, source_currency, target_currency,
                source_amount_minor, target_amount_minor,
                mid_rate, margin_bps, effective_rate, status, expires_at, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'quoted', ?, ?)
            """,
            (
                qid,
                user_id,
                source_currency.upper(),
                target_currency.upper(),
                source_amount_minor,
                target_amount_minor,
                mid_rate,
                margin_bps,
                effective_rate,
                expires_at.astimezone(timezone.utc).isoformat(),
                created_at.astimezone(timezone.utc).isoformat(),
            ),
        )
        self.conn.commit()
        q = self.get_quote(qid)
        assert q is not None
        return q

    def get_quote(self, quote_id: str) -> FxQuoteRecord | None:
        r = self.conn.execute("SELECT * FROM fx_quotes WHERE id = ?", (quote_id,)).fetchone()
        return self._row_to_quote(r) if r else None

    def get_transfer_by_idempotency(self, idempotency_key: str) -> TransferRecord | None:
        r = self.conn.execute(
            "SELECT * FROM transfers WHERE idempotency_key = ?", (idempotency_key,)
        ).fetchone()
        return self._row_to_transfer(r) if r else None

    def execute_transfer(
        self,
        *,
        user_id: str,
        source_account_id: str,
        target_account_id: str,
        source_amount_minor: int,
        quote_id: str | None,
        idempotency_key: str,
        now: datetime,
    ) -> TransferRecord:
        current = now.astimezone(timezone.utc)
        if not idempotency_key or not idempotency_key.strip():
            raise ValueError("idempotency_key is required")
        with self._tx_lock:
            try:
                self.conn.execute("BEGIN IMMEDIATE")
                existing = self.conn.execute(
                    "SELECT * FROM transfers WHERE idempotency_key = ?", (idempotency_key,)
                ).fetchone()
                if existing:
                    self.conn.commit()
                    if (
                        existing["user_id"] != user_id
                        or existing["source_account_id"] != source_account_id
                        or existing["target_account_id"] != target_account_id
                        or int(existing["source_amount_minor"]) != source_amount_minor
                        or existing["fx_quote_id"] != quote_id
                    ):
                        raise TransferIdempotencyConflictError(
                            "Idempotency-Key already used with different transfer parameters"
                        )
                    return self._row_to_transfer(existing)

                # Deterministic lock ordering (parity with PostgreSQL SELECT ... ORDER BY id FOR UPDATE)
                ordered_ids = sorted({source_account_id, target_account_id})
                locked_rows = {
                    r["id"]: r
                    for r in self.conn.execute(
                        f"SELECT * FROM accounts WHERE id IN ({','.join('?' for _ in ordered_ids)}) ORDER BY id",
                        tuple(ordered_ids),
                    ).fetchall()
                }
                src = locked_rows.get(source_account_id)
                dst = locked_rows.get(target_account_id)
                if not src or not dst:
                    raise KeyError("Source or target account not found")
                if src["user_id"] != user_id:
                    raise PermissionError("Source account does not belong to user")
                if src["id"] == dst["id"]:
                    raise ValueError("Source and target accounts must differ")
                if src["status"] != "active" or dst["status"] != "active":
                    raise ValueError("Source and target accounts must both be active")
                available_minor = int(src["balance_minor"]) - int(src["frozen_minor"] or 0)
                if available_minor < source_amount_minor:
                    raise ValueError("Insufficient available balance for transfer")

                src_cur = str(src["currency"]).upper()
                dst_cur = str(dst["currency"]).upper()
                fx_rate: str | None = None
                fx_margin_bps: int | None = None
                quote_expires_at: datetime | None = None

                if src_cur != dst_cur:
                    if not quote_id:
                        raise ValueError(
                            f"Explicit FX quote required for cross-currency transfer {src_cur} -> {dst_cur}; silent conversion is disabled"
                        )
                    q_row = self.conn.execute("SELECT * FROM fx_quotes WHERE id = ?", (quote_id,)).fetchone()
                    if not q_row:
                        raise ValueError(f"FX quote not found: {quote_id}")
                    if q_row["user_id"] != user_id:
                        raise PermissionError("FX quote does not belong to user")
                    if q_row["status"] != "quoted":
                        raise ValueError(f"FX quote is not usable (status={q_row['status']})")
                    expires_dt = _dt(q_row["expires_at"])
                    if current > expires_dt:
                        self.conn.execute("UPDATE fx_quotes SET status = 'expired' WHERE id = ?", (quote_id,))
                        self.conn.commit()
                        raise TimeoutError("FX quote has expired (30s TTL exceeded)")
                    if (
                        str(q_row["source_currency"]).upper() != src_cur
                        or str(q_row["target_currency"]).upper() != dst_cur
                        or int(q_row["source_amount_minor"]) != source_amount_minor
                    ):
                        raise ValueError("FX quote parameters do not match transfer currencies or source_amount_minor")

                    target_amount_minor = int(q_row["target_amount_minor"])
                    fx_rate = str(q_row["effective_rate"])
                    fx_margin_bps = int(q_row["margin_bps"])
                    quote_expires_at = expires_dt
                    self.conn.execute("UPDATE fx_quotes SET status = 'consumed' WHERE id = ?", (quote_id,))
                else:
                    if quote_id is not None:
                        raise ValueError("Same-currency transfers do not accept an fx_quote_id")
                    target_amount_minor = source_amount_minor

                tid = str(uuid.uuid4())
                self.conn.execute(
                    """
                    INSERT INTO transfers (
                        id, user_id, source_account_id, target_account_id,
                        source_currency, target_currency, source_amount_minor, target_amount_minor,
                        fx_quote_id, fx_rate, fx_margin_bps, quote_expires_at,
                        idempotency_key, status, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'settled', ?)
                    """,
                    (
                        tid,
                        user_id,
                        source_account_id,
                        target_account_id,
                        src_cur,
                        dst_cur,
                        source_amount_minor,
                        target_amount_minor,
                        quote_id,
                        fx_rate,
                        fx_margin_bps,
                        quote_expires_at.isoformat() if quote_expires_at else None,
                        idempotency_key,
                        current.isoformat(),
                    ),
                )
                self.conn.execute(
                    "UPDATE accounts SET balance_minor = balance_minor - ? WHERE id = ?",
                    (source_amount_minor, source_account_id),
                )
                self.conn.execute(
                    "UPDATE accounts SET balance_minor = balance_minor + ? WHERE id = ?",
                    (target_amount_minor, target_account_id),
                )

                # Per-currency balanced double-entry ledger entries
                if src_cur == dst_cur:
                    jid = str(uuid.uuid4())
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, ?, NULL, 'DEBIT', ?, ?, 'account_transfer', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid, source_account_id, source_amount_minor, src_cur, tid, "Account transfer debit", current.isoformat()),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, ?, NULL, 'CREDIT', ?, ?, 'account_transfer', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid, target_account_id, target_amount_minor, dst_cur, tid, "Account transfer credit", current.isoformat()),
                    )
                else:
                    jid_src = str(uuid.uuid4())
                    jid_dst = str(uuid.uuid4())
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, ?, NULL, 'DEBIT', ?, ?, 'fx_conversion', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid_src, source_account_id, source_amount_minor, src_cur, tid, f"FX sell {src_cur}", current.isoformat()),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, NULL, ?, 'CREDIT', ?, ?, 'fx_conversion', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid_src, f"fx_desk:{src_cur}", source_amount_minor, src_cur, tid, f"FX desk receive {src_cur}", current.isoformat()),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, NULL, ?, 'DEBIT', ?, ?, 'fx_conversion', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid_dst, f"fx_desk:{dst_cur}", target_amount_minor, dst_cur, tid, f"FX desk fund {dst_cur}", current.isoformat()),
                    )
                    self.conn.execute(
                        """
                        INSERT INTO ledger_entries (
                            id, journal_id, account_id, system_account, direction,
                            amount_minor, currency, reference_type, reference_id, description, created_at
                        ) VALUES (?, ?, ?, NULL, 'CREDIT', ?, ?, 'fx_conversion', ?, ?, ?)
                        """,
                        (str(uuid.uuid4()), jid_dst, target_account_id, target_amount_minor, dst_cur, tid, f"FX buy {dst_cur}", current.isoformat()),
                    )

                self.conn.execute(
                    """
                    INSERT INTO audit_logs (id, actor_id, action, entity_type, entity_id, ip_address, details_redacted, created_at)
                    VALUES (?, ?, 'transfer.settled', 'transfer', ?, NULL, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        user_id,
                        tid,
                        json.dumps(
                            {
                                "source_currency": src_cur,
                                "target_currency": dst_cur,
                                "source_amount_minor": source_amount_minor,
                                "target_amount_minor": target_amount_minor,
                                "fx_quote_id": quote_id,
                                "fx_rate": fx_rate,
                                "fx_margin_bps": fx_margin_bps,
                            }
                        ),
                        current.isoformat(),
                    ),
                )
                self.conn.commit()
                row = self.conn.execute("SELECT * FROM transfers WHERE id = ?", (tid,)).fetchone()
                assert row is not None
                return self._row_to_transfer(row)
            except Exception:
                self.conn.rollback()
                raise


class PostgresFxRepository(FxRepository):
    """Supabase/PostgreSQL implementation using SELECT ... FOR UPDATE transactions."""

    def __init__(self, database_url: str) -> None:
        self.database_url = database_url

    def _connect(self) -> Any:
        import psycopg  # type: ignore[import-not-found]
        from psycopg.rows import dict_row  # type: ignore[import-not-found]

        return psycopg.connect(self.database_url, row_factory=dict_row)

    def _row_to_quote(self, r: dict[str, Any]) -> FxQuoteRecord:
        return FxQuoteRecord(
            id=str(r["id"]),
            user_id=str(r["user_id"]),
            source_currency=r["source_currency"],
            target_currency=r["target_currency"],
            source_amount_minor=int(r["source_amount_minor"]),
            target_amount_minor=int(r["target_amount_minor"]),
            mid_rate=str(r["mid_rate"]),
            margin_bps=int(r["margin_bps"]),
            effective_rate=str(r["effective_rate"]),
            status=r["status"],
            expires_at=r["expires_at"],
            created_at=r["created_at"],
        )

    def _row_to_transfer(self, r: dict[str, Any]) -> TransferRecord:
        return TransferRecord(
            id=str(r["id"]),
            user_id=str(r["user_id"]),
            source_account_id=str(r["source_account_id"]),
            target_account_id=str(r["target_account_id"]),
            source_currency=r["source_currency"],
            target_currency=r["target_currency"],
            source_amount_minor=int(r["source_amount_minor"]),
            target_amount_minor=int(r["target_amount_minor"]),
            fx_quote_id=str(r["fx_quote_id"]) if r["fx_quote_id"] else None,
            fx_rate=str(r["fx_rate"]) if r["fx_rate"] is not None else None,
            fx_margin_bps=int(r["fx_margin_bps"]) if r["fx_margin_bps"] is not None else None,
            quote_expires_at=r["quote_expires_at"],
            idempotency_key=r["idempotency_key"],
            status=r["status"],
            created_at=r["created_at"],
        )

    def create_quote(
        self,
        *,
        user_id: str,
        source_currency: str,
        target_currency: str,
        source_amount_minor: int,
        target_amount_minor: int,
        mid_rate: str,
        margin_bps: int,
        effective_rate: str,
        expires_at: datetime,
        created_at: datetime,
    ) -> FxQuoteRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO fx_quotes (
                    user_id, source_currency, target_currency, source_amount_minor, target_amount_minor,
                    mid_rate, margin_bps, effective_rate, status, expires_at, created_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, 'quoted', %s, %s)
                RETURNING *
                """,
                (
                    user_id,
                    source_currency.upper(),
                    target_currency.upper(),
                    source_amount_minor,
                    target_amount_minor,
                    mid_rate,
                    margin_bps,
                    effective_rate,
                    expires_at,
                    created_at,
                ),
            )
            r = cur.fetchone()
            conn.commit()
            return self._row_to_quote(r)

    def get_quote(self, quote_id: str) -> FxQuoteRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM fx_quotes WHERE id = %s", (quote_id,))
            r = cur.fetchone()
            return self._row_to_quote(r) if r else None

    def get_transfer_by_idempotency(self, idempotency_key: str) -> TransferRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM transfers WHERE idempotency_key = %s", (idempotency_key,))
            r = cur.fetchone()
            return self._row_to_transfer(r) if r else None

    def execute_transfer(
        self,
        *,
        user_id: str,
        source_account_id: str,
        target_account_id: str,
        source_amount_minor: int,
        quote_id: str | None,
        idempotency_key: str,
        now: datetime,
    ) -> TransferRecord:
        current = now.astimezone(timezone.utc)
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SELECT * FROM transfers WHERE idempotency_key = %s", (idempotency_key,))
                    existing = cur.fetchone()
                    if existing:
                        if (
                            str(existing["user_id"]) != user_id
                            or str(existing["source_account_id"]) != source_account_id
                            or str(existing["target_account_id"]) != target_account_id
                            or int(existing["source_amount_minor"]) != source_amount_minor
                            or (str(existing["fx_quote_id"]) if existing["fx_quote_id"] else None) != quote_id
                        ):
                            raise TransferIdempotencyConflictError(
                                "Idempotency-Key already used with different transfer parameters"
                            )
                        return self._row_to_transfer(existing)

                    # Canonical sorted UUID lock order prevents deadlocks under concurrent A<->B transfers
                    ordered_ids = sorted({source_account_id, target_account_id})
                    cur.execute(
                        "SELECT * FROM accounts WHERE id = ANY(%s) ORDER BY id FOR UPDATE",
                        (ordered_ids,),
                    )
                    locked = {str(r["id"]): r for r in cur.fetchall()}
                    src = locked.get(source_account_id)
                    dst = locked.get(target_account_id)
                    if not src or not dst:
                        raise KeyError("Source or target account not found")
                    if str(src["user_id"]) != user_id:
                        raise PermissionError("Source account does not belong to user")
                    if str(src["id"]) == str(dst["id"]):
                        raise ValueError("Source and target accounts must differ")
                    if src["status"] != "active" or dst["status"] != "active":
                        raise ValueError("Source and target accounts must both be active")
                    available_minor = int(src["balance_minor"]) - int(src.get("frozen_minor") or 0)
                    if available_minor < source_amount_minor:
                        raise ValueError("Insufficient available balance for transfer")

                    src_cur = str(src["currency"]).upper()
                    dst_cur = str(dst["currency"]).upper()
                    fx_rate: str | None = None
                    fx_margin_bps: int | None = None
                    quote_expires_at: datetime | None = None

                    if src_cur != dst_cur:
                        if not quote_id:
                            raise ValueError(
                                f"Explicit FX quote required for cross-currency transfer {src_cur} -> {dst_cur}"
                            )
                        cur.execute("SELECT * FROM fx_quotes WHERE id = %s FOR UPDATE", (quote_id,))
                        q_row = cur.fetchone()
                        if not q_row:
                            raise ValueError(f"FX quote not found: {quote_id}")
                        if str(q_row["user_id"]) != user_id:
                            raise PermissionError("FX quote does not belong to user")
                        if q_row["status"] != "quoted":
                            raise ValueError(f"FX quote is not usable (status={q_row['status']})")
                        expires_dt = q_row["expires_at"]
                        if current > expires_dt:
                            cur.execute("UPDATE fx_quotes SET status = 'expired' WHERE id = %s", (quote_id,))
                            raise TimeoutError("FX quote has expired (30s TTL exceeded)")
                        if (
                            str(q_row["source_currency"]).upper() != src_cur
                            or str(q_row["target_currency"]).upper() != dst_cur
                            or int(q_row["source_amount_minor"]) != source_amount_minor
                        ):
                            raise ValueError("FX quote parameters do not match transfer currencies or source_amount_minor")
                        target_amount_minor = int(q_row["target_amount_minor"])
                        fx_rate = str(q_row["effective_rate"])
                        fx_margin_bps = int(q_row["margin_bps"])
                        quote_expires_at = expires_dt
                        cur.execute("UPDATE fx_quotes SET status = 'consumed' WHERE id = %s", (quote_id,))
                    else:
                        if quote_id is not None:
                            raise ValueError("Same-currency transfers do not accept an fx_quote_id")
                        target_amount_minor = source_amount_minor

                    cur.execute(
                        """
                        INSERT INTO transfers (
                            user_id, source_account_id, target_account_id,
                            source_currency, target_currency, source_amount_minor, target_amount_minor,
                            fx_quote_id, fx_rate, fx_margin_bps, quote_expires_at,
                            idempotency_key, status, created_at
                        ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, 'settled', %s)
                        RETURNING *
                        """,
                        (
                            user_id,
                            source_account_id,
                            target_account_id,
                            src_cur,
                            dst_cur,
                            source_amount_minor,
                            target_amount_minor,
                            quote_id,
                            fx_rate,
                            fx_margin_bps,
                            quote_expires_at,
                            idempotency_key,
                            current,
                        ),
                    )
                    t_row = cur.fetchone()
                    cur.execute(
                        "UPDATE accounts SET balance_minor = balance_minor - %s, updated_at = NOW() WHERE id = %s",
                        (source_amount_minor, source_account_id),
                    )
                    cur.execute(
                        "UPDATE accounts SET balance_minor = balance_minor + %s, updated_at = NOW() WHERE id = %s",
                        (target_amount_minor, target_account_id),
                    )
                    tid = str(t_row["id"])
                    if src_cur == dst_cur:
                        jid = str(uuid.uuid4())
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'DEBIT', %s, %s, 'account_transfer', %s, 'Account transfer debit')
                            """,
                            (jid, source_account_id, source_amount_minor, src_cur, tid),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'CREDIT', %s, %s, 'account_transfer', %s, 'Account transfer credit')
                            """,
                            (jid, target_account_id, target_amount_minor, dst_cur, tid),
                        )
                    else:
                        jid_src = str(uuid.uuid4())
                        jid_dst = str(uuid.uuid4())
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'DEBIT', %s, %s, 'fx_conversion', %s, %s)
                            """,
                            (jid_src, source_account_id, source_amount_minor, src_cur, tid, f"FX sell {src_cur}"),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, system_account, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'CREDIT', %s, %s, 'fx_conversion', %s, %s)
                            """,
                            (jid_src, f"fx_desk:{src_cur}", source_amount_minor, src_cur, tid, f"FX desk receive {src_cur}"),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, system_account, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'DEBIT', %s, %s, 'fx_conversion', %s, %s)
                            """,
                            (jid_dst, f"fx_desk:{dst_cur}", target_amount_minor, dst_cur, tid, f"FX desk fund {dst_cur}"),
                        )
                        cur.execute(
                            """
                            INSERT INTO ledger_entries (
                                journal_id, account_id, direction, amount_minor, currency,
                                reference_type, reference_id, description
                            ) VALUES (%s, %s, 'CREDIT', %s, %s, 'fx_conversion', %s, %s)
                            """,
                            (jid_dst, target_account_id, target_amount_minor, dst_cur, tid, f"FX buy {dst_cur}"),
                        )
                    cur.execute(
                        """
                        INSERT INTO audit_logs (actor_id, action, entity_type, entity_id, details_redacted)
                        VALUES (%s, 'transfer.settled', 'transfer', %s, %s::jsonb)
                        """,
                        (
                            user_id,
                            str(t_row["id"]),
                            json.dumps(
                                {
                                    "source_currency": src_cur,
                                    "target_currency": dst_cur,
                                    "source_amount_minor": source_amount_minor,
                                    "target_amount_minor": target_amount_minor,
                                    "fx_quote_id": quote_id,
                                    "fx_rate": fx_rate,
                                    "fx_margin_bps": fx_margin_bps,
                                }
                            ),
                        ),
                    )
                    return self._row_to_transfer(t_row)
