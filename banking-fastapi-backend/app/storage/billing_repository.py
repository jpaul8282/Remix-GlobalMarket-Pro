from __future__ import annotations

import json
import sqlite3
import uuid
from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any


@dataclass(frozen=True)
class PlanRecord:
    id: str
    code: str
    name: str
    interval: str  # "monthly" | "annual" | "free"
    active: bool


@dataclass(frozen=True)
class PlanPriceRecord:
    id: str
    plan_id: str
    currency: str
    amount_minor: int
    vat_bps: int


@dataclass(frozen=True)
class PaymentMethodRecord:
    id: str
    user_id: str
    provider: str
    token: str
    payer_ref: str | None
    method: str
    brand: str
    last4: str
    exp_mmyy: str
    consent_given: bool
    is_default: bool
    status: str


@dataclass(frozen=True)
class SubscriptionRecord:
    id: str
    user_id: str
    plan_id: str
    payment_method_id: str | None
    currency: str
    status: str  # "active" | "past_due" | "requires_action" | "downgraded" | "canceled"
    current_period_start: datetime
    current_period_end: datetime
    cancel_at_period_end: bool
    grace_until: datetime | None
    retry_count: int
    first_failed_at: datetime | None
    next_retry_at: datetime | None
    last_invoice_id: str | None


@dataclass(frozen=True)
class InvoiceRecord:
    id: str
    invoice_number: str
    subscription_id: str
    user_id: str
    currency: str
    subtotal_minor: int
    vat_bps: int
    vat_minor: int
    total_minor: int
    status: str  # "open" | "paid" | "past_due" | "requires_action" | "void"
    payment_order_id: str | None
    gateway_transaction_id: str | None
    auth_challenge_token: str | None
    auth_challenge_url: str | None
    issued_at: datetime
    paid_at: datetime | None


@dataclass(frozen=True)
class BillingNotificationRecord:
    id: str
    user_id: str
    subscription_id: str | None
    notification_type: str
    recipient_email: str
    subject: str
    body: str
    action_url: str | None
    created_at: datetime


def _parse_dt(val: Any) -> datetime | None:
    if val is None or val == "":
        return None
    if isinstance(val, datetime):
        return val if val.tzinfo else val.replace(tzinfo=timezone.utc)
    dt = datetime.fromisoformat(str(val))
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def _iso(val: datetime | None) -> str | None:
    if val is None:
        return None
    return val.astimezone(timezone.utc).isoformat()


class BillingRepository(ABC):
    """Repository for tokenized payment methods, plans, subscriptions, invoices, and notifications."""

    @abstractmethod
    def upsert_plan(self, *, code: str, name: str, interval: str, active: bool = True) -> PlanRecord: ...

    @abstractmethod
    def upsert_plan_price(
        self, *, plan_id: str, currency: str, amount_minor: int, vat_bps: int = 2100
    ) -> PlanPriceRecord: ...

    @abstractmethod
    def get_plan_by_id(self, plan_id: str) -> PlanRecord | None: ...

    @abstractmethod
    def get_plan_by_code(self, code: str) -> PlanRecord | None: ...

    @abstractmethod
    def get_plan_price(self, plan_id: str, currency: str) -> PlanPriceRecord | None: ...

    @abstractmethod
    def list_active_plans(self) -> list[PlanRecord]: ...

    @abstractmethod
    def list_plan_prices(self, plan_id: str) -> list[PlanPriceRecord]: ...

    @abstractmethod
    def save_payment_method(
        self,
        *,
        user_id: str,
        provider: str,
        token: str,
        payer_ref: str | None,
        method: str,
        brand: str,
        last4: str,
        exp_mmyy: str,
        consent_given: bool,
        set_default: bool = True,
    ) -> PaymentMethodRecord: ...

    @abstractmethod
    def list_payment_methods(self, user_id: str) -> list[PaymentMethodRecord]: ...

    @abstractmethod
    def get_payment_method(self, payment_method_id: str) -> PaymentMethodRecord | None: ...

    @abstractmethod
    def revoke_payment_method(self, user_id: str, payment_method_id: str) -> PaymentMethodRecord: ...

    @abstractmethod
    def create_subscription(
        self,
        *,
        user_id: str,
        plan_id: str,
        payment_method_id: str | None,
        currency: str,
        current_period_start: datetime,
        current_period_end: datetime,
        status: str = "active",
    ) -> SubscriptionRecord: ...

    @abstractmethod
    def get_subscription(self, subscription_id: str) -> SubscriptionRecord | None: ...

    @abstractmethod
    def get_subscription_for_user(self, user_id: str) -> SubscriptionRecord | None: ...

    @abstractmethod
    def list_due_subscriptions(self, now: datetime) -> list[SubscriptionRecord]: ...

    @abstractmethod
    def update_subscription(
        self,
        subscription_id: str,
        *,
        plan_id: str | None = None,
        payment_method_id: str | None = None,
        status: str | None = None,
        current_period_start: datetime | None = None,
        current_period_end: datetime | None = None,
        cancel_at_period_end: bool | None = None,
        grace_until: datetime | None = ...,  # type: ignore[assignment]
        retry_count: int | None = None,
        first_failed_at: datetime | None = ...,  # type: ignore[assignment]
        next_retry_at: datetime | None = ...,  # type: ignore[assignment]
        last_invoice_id: str | None = None,
    ) -> SubscriptionRecord: ...

    @abstractmethod
    def create_invoice(
        self,
        *,
        subscription_id: str,
        user_id: str,
        currency: str,
        subtotal_minor: int,
        vat_bps: int,
        issued_at: datetime,
        payment_order_id: str | None = None,
    ) -> InvoiceRecord: ...

    @abstractmethod
    def update_invoice(
        self,
        invoice_id: str,
        *,
        status: str,
        payment_order_id: str | None = None,
        gateway_transaction_id: str | None = None,
        auth_challenge_token: str | None = None,
        auth_challenge_url: str | None = None,
        paid_at: datetime | None = None,
    ) -> InvoiceRecord: ...

    @abstractmethod
    def get_invoice(self, invoice_id: str) -> InvoiceRecord | None: ...

    @abstractmethod
    def get_invoice_by_auth_token(self, auth_token: str) -> InvoiceRecord | None: ...

    @abstractmethod
    def get_invoice_by_order_id(self, order_id: str) -> InvoiceRecord | None: ...

    @abstractmethod
    def list_invoices(self, user_id: str) -> list[InvoiceRecord]: ...

    @abstractmethod
    def record_notification(
        self,
        *,
        user_id: str,
        subscription_id: str | None,
        notification_type: str,
        recipient_email: str,
        subject: str,
        body: str,
        action_url: str | None = None,
        created_at: datetime | None = None,
    ) -> BillingNotificationRecord: ...

    @abstractmethod
    def list_notifications(self, user_id: str) -> list[BillingNotificationRecord]: ...


class SqliteBillingRepository(BillingRepository):
    """SQLite billing store sharing connection with SqliteBankingRepository for local tests."""

    def __init__(self, conn: sqlite3.Connection | None = None) -> None:
        self.conn = conn or sqlite3.connect(":memory:", check_same_thread=False)
        self.conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        self.conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS plans (
                id TEXT PRIMARY KEY,
                code TEXT NOT NULL UNIQUE,
                name TEXT NOT NULL,
                interval TEXT NOT NULL CHECK (interval IN ('monthly', 'annual', 'free')),
                active INTEGER NOT NULL DEFAULT 1,
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS plan_prices (
                id TEXT PRIMARY KEY,
                plan_id TEXT NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
                currency TEXT NOT NULL,
                amount_minor INTEGER NOT NULL CHECK (amount_minor >= 0),
                vat_bps INTEGER NOT NULL DEFAULT 2100,
                UNIQUE (plan_id, currency)
            );
            CREATE TABLE IF NOT EXISTS payment_methods (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                provider TEXT NOT NULL,
                token TEXT NOT NULL,
                payer_ref TEXT,
                method TEXT NOT NULL DEFAULT 'card',
                brand TEXT NOT NULL DEFAULT 'CARD',
                last4 TEXT NOT NULL DEFAULT '',
                exp_mmyy TEXT NOT NULL DEFAULT '',
                consent_given INTEGER NOT NULL CHECK (consent_given = 1),
                consent_at TEXT NOT NULL,
                is_default INTEGER NOT NULL DEFAULT 1,
                status TEXT NOT NULL DEFAULT 'active',
                created_at TEXT NOT NULL,
                UNIQUE (user_id, provider, token)
            );
            CREATE TABLE IF NOT EXISTS subscriptions (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                plan_id TEXT NOT NULL REFERENCES plans(id),
                payment_method_id TEXT REFERENCES payment_methods(id),
                currency TEXT NOT NULL DEFAULT 'EUR',
                status TEXT NOT NULL DEFAULT 'active',
                current_period_start TEXT NOT NULL,
                current_period_end TEXT NOT NULL,
                cancel_at_period_end INTEGER NOT NULL DEFAULT 0,
                grace_until TEXT,
                retry_count INTEGER NOT NULL DEFAULT 0,
                first_failed_at TEXT,
                next_retry_at TEXT,
                last_invoice_id TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS invoices (
                id TEXT PRIMARY KEY,
                invoice_number TEXT NOT NULL UNIQUE,
                subscription_id TEXT NOT NULL REFERENCES subscriptions(id),
                user_id TEXT NOT NULL,
                currency TEXT NOT NULL,
                subtotal_minor INTEGER NOT NULL,
                vat_bps INTEGER NOT NULL DEFAULT 2100,
                vat_minor INTEGER NOT NULL,
                total_minor INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'open',
                payment_order_id TEXT,
                gateway_transaction_id TEXT,
                auth_challenge_token TEXT UNIQUE,
                auth_challenge_url TEXT,
                issued_at TEXT NOT NULL,
                paid_at TEXT
            );
            CREATE TABLE IF NOT EXISTS billing_notifications (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                subscription_id TEXT,
                notification_type TEXT NOT NULL,
                recipient_email TEXT NOT NULL,
                subject TEXT NOT NULL,
                body TEXT NOT NULL,
                action_url TEXT,
                created_at TEXT NOT NULL
            );
            """
        )
        self.conn.commit()

    def upsert_plan(self, *, code: str, name: str, interval: str, active: bool = True) -> PlanRecord:
        existing = self.get_plan_by_code(code)
        if existing:
            self.conn.execute(
                "UPDATE plans SET name = ?, interval = ?, active = ? WHERE id = ?",
                (name, interval, 1 if active else 0, existing.id),
            )
            self.conn.commit()
            return PlanRecord(id=existing.id, code=code, name=name, interval=interval, active=active)
        pid = str(uuid.uuid4())
        now = datetime.now(timezone.utc).isoformat()
        self.conn.execute(
            "INSERT INTO plans (id, code, name, interval, active, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            (pid, code, name, interval, 1 if active else 0, now),
        )
        self.conn.commit()
        return PlanRecord(id=pid, code=code, name=name, interval=interval, active=active)

    def upsert_plan_price(
        self, *, plan_id: str, currency: str, amount_minor: int, vat_bps: int = 2100
    ) -> PlanPriceRecord:
        cur_code = currency.strip().upper()
        existing = self.get_plan_price(plan_id, cur_code)
        if existing:
            self.conn.execute(
                "UPDATE plan_prices SET amount_minor = ?, vat_bps = ? WHERE id = ?",
                (amount_minor, vat_bps, existing.id),
            )
            self.conn.commit()
            return PlanPriceRecord(id=existing.id, plan_id=plan_id, currency=cur_code, amount_minor=amount_minor, vat_bps=vat_bps)
        pp_id = str(uuid.uuid4())
        self.conn.execute(
            "INSERT INTO plan_prices (id, plan_id, currency, amount_minor, vat_bps) VALUES (?, ?, ?, ?, ?)",
            (pp_id, plan_id, cur_code, amount_minor, vat_bps),
        )
        self.conn.commit()
        return PlanPriceRecord(id=pp_id, plan_id=plan_id, currency=cur_code, amount_minor=amount_minor, vat_bps=vat_bps)

    def get_plan_by_id(self, plan_id: str) -> PlanRecord | None:
        r = self.conn.execute("SELECT * FROM plans WHERE id = ?", (plan_id,)).fetchone()
        if not r:
            return None
        return PlanRecord(id=r["id"], code=r["code"], name=r["name"], interval=r["interval"], active=bool(r["active"]))

    def get_plan_by_code(self, code: str) -> PlanRecord | None:
        r = self.conn.execute("SELECT * FROM plans WHERE code = ?", (code,)).fetchone()
        if not r:
            return None
        return PlanRecord(id=r["id"], code=r["code"], name=r["name"], interval=r["interval"], active=bool(r["active"]))

    def get_plan_price(self, plan_id: str, currency: str) -> PlanPriceRecord | None:
        r = self.conn.execute(
            "SELECT * FROM plan_prices WHERE plan_id = ? AND currency = ?",
            (plan_id, currency.strip().upper()),
        ).fetchone()
        if not r:
            return None
        return PlanPriceRecord(
            id=r["id"],
            plan_id=r["plan_id"],
            currency=r["currency"],
            amount_minor=int(r["amount_minor"]),
            vat_bps=int(r["vat_bps"]),
        )

    def list_active_plans(self) -> list[PlanRecord]:
        rows = self.conn.execute("SELECT * FROM plans WHERE active = 1 ORDER BY code ASC").fetchall()
        return [
            PlanRecord(
                id=r["id"],
                code=r["code"],
                name=r["name"],
                interval=r["interval"],
                active=bool(r["active"]),
            )
            for r in rows
        ]

    def list_plan_prices(self, plan_id: str) -> list[PlanPriceRecord]:
        rows = self.conn.execute(
            "SELECT * FROM plan_prices WHERE plan_id = ? ORDER BY currency ASC",
            (plan_id,),
        ).fetchall()
        return [
            PlanPriceRecord(
                id=r["id"],
                plan_id=r["plan_id"],
                currency=r["currency"],
                amount_minor=int(r["amount_minor"]),
                vat_bps=int(r["vat_bps"]),
            )
            for r in rows
        ]

    def save_payment_method(
        self,
        *,
        user_id: str,
        provider: str,
        token: str,
        payer_ref: str | None,
        method: str,
        brand: str,
        last4: str,
        exp_mmyy: str,
        consent_given: bool,
        set_default: bool = True,
    ) -> PaymentMethodRecord:
        if not consent_given:
            raise ValueError("Explicit customer consent is required to store a payment method token")
        clean_token = token.strip()
        if not clean_token:
            raise ValueError("Token is required")
        # Never store PAN: clamp strictly to last 4 digits max
        clean_last4 = "".join(ch for ch in (last4 or "") if ch.isdigit())[-4:]
        now = datetime.now(timezone.utc).isoformat()
        if set_default:
            self.conn.execute("UPDATE payment_methods SET is_default = 0 WHERE user_id = ?", (user_id,))

        existing = self.conn.execute(
            "SELECT * FROM payment_methods WHERE user_id = ? AND provider = ? AND token = ?",
            (user_id, provider, clean_token),
        ).fetchone()
        if existing:
            self.conn.execute(
                """
                UPDATE payment_methods
                SET payer_ref = ?, method = ?, brand = ?, last4 = ?, exp_mmyy = ?,
                    is_default = ?, status = 'active'
                WHERE id = ?
                """,
                (payer_ref, method.lower(), brand.upper(), clean_last4, exp_mmyy, 1 if set_default else 0, existing["id"]),
            )
            self.conn.commit()
            pm = self.get_payment_method(existing["id"])
            assert pm is not None
            return pm

        pm_id = str(uuid.uuid4())
        self.conn.execute(
            """
            INSERT INTO payment_methods (
                id, user_id, provider, token, payer_ref, method, brand, last4, exp_mmyy,
                consent_given, consent_at, is_default, status, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, 'active', ?)
            """,
            (
                pm_id,
                user_id,
                provider,
                clean_token,
                payer_ref,
                method.lower(),
                brand.upper(),
                clean_last4,
                exp_mmyy,
                now,
                1 if set_default else 0,
                now,
            ),
        )
        self.conn.commit()
        pm = self.get_payment_method(pm_id)
        assert pm is not None
        return pm

    def _row_to_pm(self, r: sqlite3.Row) -> PaymentMethodRecord:
        return PaymentMethodRecord(
            id=r["id"],
            user_id=r["user_id"],
            provider=r["provider"],
            token=r["token"],
            payer_ref=r["payer_ref"],
            method=r["method"],
            brand=r["brand"],
            last4=r["last4"],
            exp_mmyy=r["exp_mmyy"],
            consent_given=bool(r["consent_given"]),
            is_default=bool(r["is_default"]),
            status=r["status"],
        )

    def list_payment_methods(self, user_id: str) -> list[PaymentMethodRecord]:
        rows = self.conn.execute(
            "SELECT * FROM payment_methods WHERE user_id = ? AND status = 'active' ORDER BY is_default DESC, created_at DESC",
            (user_id,),
        ).fetchall()
        return [self._row_to_pm(r) for r in rows]

    def get_payment_method(self, payment_method_id: str) -> PaymentMethodRecord | None:
        r = self.conn.execute("SELECT * FROM payment_methods WHERE id = ?", (payment_method_id,)).fetchone()
        return self._row_to_pm(r) if r else None

    def revoke_payment_method(self, user_id: str, payment_method_id: str) -> PaymentMethodRecord:
        existing = self.get_payment_method(payment_method_id)
        if existing is None or existing.user_id != user_id:
            raise KeyError(f"Payment method not found: {payment_method_id}")
        self.conn.execute(
            "UPDATE payment_methods SET status = 'revoked', is_default = 0 WHERE id = ? AND user_id = ?",
            (payment_method_id, user_id),
        )
        self.conn.execute(
            "UPDATE subscriptions SET payment_method_id = NULL WHERE user_id = ? AND payment_method_id = ?",
            (user_id, payment_method_id),
        )
        self.conn.commit()
        revoked = self.get_payment_method(payment_method_id)
        assert revoked is not None
        return revoked

    def _row_to_sub(self, r: sqlite3.Row) -> SubscriptionRecord:
        return SubscriptionRecord(
            id=r["id"],
            user_id=r["user_id"],
            plan_id=r["plan_id"],
            payment_method_id=r["payment_method_id"],
            currency=r["currency"],
            status=r["status"],
            current_period_start=_parse_dt(r["current_period_start"]) or datetime.now(timezone.utc),
            current_period_end=_parse_dt(r["current_period_end"]) or datetime.now(timezone.utc),
            cancel_at_period_end=bool(r["cancel_at_period_end"]),
            grace_until=_parse_dt(r["grace_until"]),
            retry_count=int(r["retry_count"]),
            first_failed_at=_parse_dt(r["first_failed_at"]),
            next_retry_at=_parse_dt(r["next_retry_at"]),
            last_invoice_id=r["last_invoice_id"],
        )

    def create_subscription(
        self,
        *,
        user_id: str,
        plan_id: str,
        payment_method_id: str | None,
        currency: str,
        current_period_start: datetime,
        current_period_end: datetime,
        status: str = "active",
    ) -> SubscriptionRecord:
        sub_id = str(uuid.uuid4())
        now = datetime.now(timezone.utc).isoformat()
        self.conn.execute(
            """
            INSERT INTO subscriptions (
                id, user_id, plan_id, payment_method_id, currency, status,
                current_period_start, current_period_end, cancel_at_period_end,
                retry_count, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?, ?)
            """,
            (
                sub_id,
                user_id,
                plan_id,
                payment_method_id,
                currency.strip().upper(),
                status,
                _iso(current_period_start),
                _iso(current_period_end),
                now,
                now,
            ),
        )
        self.conn.commit()
        sub = self.get_subscription(sub_id)
        assert sub is not None
        return sub

    def get_subscription(self, subscription_id: str) -> SubscriptionRecord | None:
        r = self.conn.execute("SELECT * FROM subscriptions WHERE id = ?", (subscription_id,)).fetchone()
        return self._row_to_sub(r) if r else None

    def get_subscription_for_user(self, user_id: str) -> SubscriptionRecord | None:
        r = self.conn.execute(
            "SELECT * FROM subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT 1",
            (user_id,),
        ).fetchone()
        return self._row_to_sub(r) if r else None

    def list_due_subscriptions(self, now: datetime) -> list[SubscriptionRecord]:
        cutoff = _iso(now)
        rows = self.conn.execute(
            """
            SELECT * FROM subscriptions
            WHERE (status = 'active' AND current_period_end <= ?)
               OR (status = 'past_due' AND (
                    (next_retry_at IS NOT NULL AND next_retry_at <= ?)
                    OR (grace_until IS NOT NULL AND grace_until <= ?)
               ))
            ORDER BY current_period_end ASC
            """,
            (cutoff, cutoff, cutoff),
        ).fetchall()
        return [self._row_to_sub(r) for r in rows]

    def update_subscription(
        self,
        subscription_id: str,
        *,
        plan_id: str | None = None,
        payment_method_id: str | None = None,
        status: str | None = None,
        current_period_start: datetime | None = None,
        current_period_end: datetime | None = None,
        cancel_at_period_end: bool | None = None,
        grace_until: datetime | None = ...,  # type: ignore[assignment]
        retry_count: int | None = None,
        first_failed_at: datetime | None = ...,  # type: ignore[assignment]
        next_retry_at: datetime | None = ...,  # type: ignore[assignment]
        last_invoice_id: str | None = None,
    ) -> SubscriptionRecord:
        sets: list[str] = ["updated_at = ?"]
        vals: list[Any] = [datetime.now(timezone.utc).isoformat()]
        if plan_id is not None:
            sets.append("plan_id = ?")
            vals.append(plan_id)
        if payment_method_id is not None:
            sets.append("payment_method_id = ?")
            vals.append(payment_method_id)
        if status is not None:
            sets.append("status = ?")
            vals.append(status)
        if current_period_start is not None:
            sets.append("current_period_start = ?")
            vals.append(_iso(current_period_start))
        if current_period_end is not None:
            sets.append("current_period_end = ?")
            vals.append(_iso(current_period_end))
        if cancel_at_period_end is not None:
            sets.append("cancel_at_period_end = ?")
            vals.append(1 if cancel_at_period_end else 0)
        if grace_until is not ...:
            sets.append("grace_until = ?")
            vals.append(_iso(grace_until))
        if retry_count is not None:
            sets.append("retry_count = ?")
            vals.append(retry_count)
        if first_failed_at is not ...:
            sets.append("first_failed_at = ?")
            vals.append(_iso(first_failed_at))
        if next_retry_at is not ...:
            sets.append("next_retry_at = ?")
            vals.append(_iso(next_retry_at))
        if last_invoice_id is not None:
            sets.append("last_invoice_id = ?")
            vals.append(last_invoice_id)

        vals.append(subscription_id)
        self.conn.execute(f"UPDATE subscriptions SET {', '.join(sets)} WHERE id = ?", vals)
        self.conn.commit()
        sub = self.get_subscription(subscription_id)
        if not sub:
            raise KeyError(f"Subscription not found: {subscription_id}")
        return sub

    def _row_to_inv(self, r: sqlite3.Row) -> InvoiceRecord:
        return InvoiceRecord(
            id=r["id"],
            invoice_number=r["invoice_number"],
            subscription_id=r["subscription_id"],
            user_id=r["user_id"],
            currency=r["currency"],
            subtotal_minor=int(r["subtotal_minor"]),
            vat_bps=int(r["vat_bps"]),
            vat_minor=int(r["vat_minor"]),
            total_minor=int(r["total_minor"]),
            status=r["status"],
            payment_order_id=r["payment_order_id"],
            gateway_transaction_id=r["gateway_transaction_id"],
            auth_challenge_token=r["auth_challenge_token"],
            auth_challenge_url=r["auth_challenge_url"],
            issued_at=_parse_dt(r["issued_at"]) or datetime.now(timezone.utc),
            paid_at=_parse_dt(r["paid_at"]),
        )

    def create_invoice(
        self,
        *,
        subscription_id: str,
        user_id: str,
        currency: str,
        subtotal_minor: int,
        vat_bps: int,
        issued_at: datetime,
        payment_order_id: str | None = None,
    ) -> InvoiceRecord:
        vat_minor = (subtotal_minor * vat_bps + 5000) // 10000
        total_minor = subtotal_minor + vat_minor
        inv_id = str(uuid.uuid4())
        inv_number = f"INV-{issued_at.strftime('%Y%m%d')}-{uuid.uuid4().hex[:6].upper()}"
        self.conn.execute(
            """
            INSERT INTO invoices (
                id, invoice_number, subscription_id, user_id, currency,
                subtotal_minor, vat_bps, vat_minor, total_minor, status,
                payment_order_id, issued_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'open', ?, ?)
            """,
            (
                inv_id,
                inv_number,
                subscription_id,
                user_id,
                currency.strip().upper(),
                subtotal_minor,
                vat_bps,
                vat_minor,
                total_minor,
                payment_order_id,
                _iso(issued_at),
            ),
        )
        self.conn.commit()
        inv = self.get_invoice(inv_id)
        assert inv is not None
        return inv

    def update_invoice(
        self,
        invoice_id: str,
        *,
        status: str,
        payment_order_id: str | None = None,
        gateway_transaction_id: str | None = None,
        auth_challenge_token: str | None = None,
        auth_challenge_url: str | None = None,
        paid_at: datetime | None = None,
    ) -> InvoiceRecord:
        self.conn.execute(
            """
            UPDATE invoices
            SET status = ?,
                payment_order_id = COALESCE(?, payment_order_id),
                gateway_transaction_id = COALESCE(?, gateway_transaction_id),
                auth_challenge_token = COALESCE(?, auth_challenge_token),
                auth_challenge_url = COALESCE(?, auth_challenge_url),
                paid_at = COALESCE(?, paid_at)
            WHERE id = ?
            """,
            (
                status,
                payment_order_id,
                gateway_transaction_id,
                auth_challenge_token,
                auth_challenge_url,
                _iso(paid_at),
                invoice_id,
            ),
        )
        self.conn.commit()
        inv = self.get_invoice(invoice_id)
        if not inv:
            raise KeyError(f"Invoice not found: {invoice_id}")
        return inv

    def get_invoice(self, invoice_id: str) -> InvoiceRecord | None:
        r = self.conn.execute("SELECT * FROM invoices WHERE id = ?", (invoice_id,)).fetchone()
        return self._row_to_inv(r) if r else None

    def get_invoice_by_auth_token(self, auth_token: str) -> InvoiceRecord | None:
        r = self.conn.execute(
            "SELECT * FROM invoices WHERE auth_challenge_token = ?", (auth_token,)
        ).fetchone()
        return self._row_to_inv(r) if r else None

    def get_invoice_by_order_id(self, order_id: str) -> InvoiceRecord | None:
        r = self.conn.execute(
            "SELECT * FROM invoices WHERE payment_order_id = ?", (order_id,)
        ).fetchone()
        return self._row_to_inv(r) if r else None

    def list_invoices(self, user_id: str) -> list[InvoiceRecord]:
        rows = self.conn.execute(
            "SELECT * FROM invoices WHERE user_id = ? ORDER BY issued_at DESC", (user_id,)
        ).fetchall()
        return [self._row_to_inv(r) for r in rows]

    def record_notification(
        self,
        *,
        user_id: str,
        subscription_id: str | None,
        notification_type: str,
        recipient_email: str,
        subject: str,
        body: str,
        action_url: str | None = None,
        created_at: datetime | None = None,
    ) -> BillingNotificationRecord:
        nid = str(uuid.uuid4())
        ts = created_at or datetime.now(timezone.utc)
        self.conn.execute(
            """
            INSERT INTO billing_notifications (
                id, user_id, subscription_id, notification_type, recipient_email,
                subject, body, action_url, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (nid, user_id, subscription_id, notification_type, recipient_email, subject, body, action_url, _iso(ts)),
        )
        self.conn.commit()
        return BillingNotificationRecord(
            id=nid,
            user_id=user_id,
            subscription_id=subscription_id,
            notification_type=notification_type,
            recipient_email=recipient_email,
            subject=subject,
            body=body,
            action_url=action_url,
            created_at=ts,
        )

    def list_notifications(self, user_id: str) -> list[BillingNotificationRecord]:
        rows = self.conn.execute(
            "SELECT * FROM billing_notifications WHERE user_id = ? ORDER BY created_at DESC", (user_id,)
        ).fetchall()
        return [
            BillingNotificationRecord(
                id=r["id"],
                user_id=r["user_id"],
                subscription_id=r["subscription_id"],
                notification_type=r["notification_type"],
                recipient_email=r["recipient_email"],
                subject=r["subject"],
                body=r["body"],
                action_url=r["action_url"],
                created_at=_parse_dt(r["created_at"]) or datetime.now(timezone.utc),
            )
            for r in rows
        ]


class PostgresBillingRepository(BillingRepository):
    """Supabase/PostgreSQL implementation of BillingRepository."""

    def __init__(self, database_url: str) -> None:
        self.database_url = database_url

    def _connect(self) -> Any:
        import psycopg  # type: ignore[import-not-found]
        from psycopg.rows import dict_row  # type: ignore[import-not-found]

        return psycopg.connect(self.database_url, row_factory=dict_row)

    def upsert_plan(self, *, code: str, name: str, interval: str, active: bool = True) -> PlanRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO plans (code, name, interval, active)
                VALUES (%s, %s, %s, %s)
                ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name, interval = EXCLUDED.interval, active = EXCLUDED.active
                RETURNING *
                """,
                (code, name, interval, active),
            )
            r = cur.fetchone()
            conn.commit()
            return PlanRecord(id=str(r["id"]), code=r["code"], name=r["name"], interval=r["interval"], active=bool(r["active"]))

    def upsert_plan_price(
        self, *, plan_id: str, currency: str, amount_minor: int, vat_bps: int = 2100
    ) -> PlanPriceRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO plan_prices (plan_id, currency, amount_minor, vat_bps)
                VALUES (%s, %s, %s, %s)
                ON CONFLICT (plan_id, currency) DO UPDATE SET amount_minor = EXCLUDED.amount_minor, vat_bps = EXCLUDED.vat_bps
                RETURNING *
                """,
                (plan_id, currency.strip().upper(), amount_minor, vat_bps),
            )
            r = cur.fetchone()
            conn.commit()
            return PlanPriceRecord(
                id=str(r["id"]),
                plan_id=str(r["plan_id"]),
                currency=r["currency"],
                amount_minor=int(r["amount_minor"]),
                vat_bps=int(r["vat_bps"]),
            )

    def get_plan_by_id(self, plan_id: str) -> PlanRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM plans WHERE id = %s", (plan_id,))
            r = cur.fetchone()
            return PlanRecord(id=str(r["id"]), code=r["code"], name=r["name"], interval=r["interval"], active=bool(r["active"])) if r else None

    def get_plan_by_code(self, code: str) -> PlanRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM plans WHERE code = %s", (code,))
            r = cur.fetchone()
            return PlanRecord(id=str(r["id"]), code=r["code"], name=r["name"], interval=r["interval"], active=bool(r["active"])) if r else None

    def get_plan_price(self, plan_id: str, currency: str) -> PlanPriceRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM plan_prices WHERE plan_id = %s AND currency = %s",
                (plan_id, currency.strip().upper()),
            )
            r = cur.fetchone()
            return (
                PlanPriceRecord(
                    id=str(r["id"]),
                    plan_id=str(r["plan_id"]),
                    currency=r["currency"],
                    amount_minor=int(r["amount_minor"]),
                    vat_bps=int(r["vat_bps"]),
                )
                if r
                else None
            )

    def list_active_plans(self) -> list[PlanRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM plans WHERE active = TRUE ORDER BY code ASC")
            return [
                PlanRecord(
                    id=str(r["id"]),
                    code=r["code"],
                    name=r["name"],
                    interval=r["interval"],
                    active=bool(r["active"]),
                )
                for r in cur.fetchall()
            ]

    def list_plan_prices(self, plan_id: str) -> list[PlanPriceRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM plan_prices WHERE plan_id = %s ORDER BY currency ASC",
                (plan_id,),
            )
            return [
                PlanPriceRecord(
                    id=str(r["id"]),
                    plan_id=str(r["plan_id"]),
                    currency=r["currency"],
                    amount_minor=int(r["amount_minor"]),
                    vat_bps=int(r["vat_bps"]),
                )
                for r in cur.fetchall()
            ]

    def save_payment_method(
        self,
        *,
        user_id: str,
        provider: str,
        token: str,
        payer_ref: str | None,
        method: str,
        brand: str,
        last4: str,
        exp_mmyy: str,
        consent_given: bool,
        set_default: bool = True,
    ) -> PaymentMethodRecord:
        if not consent_given:
            raise ValueError("Explicit customer consent is required to store a payment method token")
        clean_last4 = "".join(ch for ch in (last4 or "") if ch.isdigit())[-4:]
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    if set_default:
                        cur.execute("UPDATE payment_methods SET is_default = FALSE WHERE user_id = %s", (user_id,))
                    cur.execute(
                        """
                        INSERT INTO payment_methods (
                            user_id, provider, token, payer_ref, method, brand, last4, exp_mmyy, consent_given, is_default
                        ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, TRUE, %s)
                        ON CONFLICT (user_id, provider, token) DO UPDATE
                        SET payer_ref = EXCLUDED.payer_ref, method = EXCLUDED.method, brand = EXCLUDED.brand,
                            last4 = EXCLUDED.last4, exp_mmyy = EXCLUDED.exp_mmyy, is_default = EXCLUDED.is_default,
                            status = 'active'
                        RETURNING *
                        """,
                        (user_id, provider, token.strip(), payer_ref, method.lower(), brand.upper(), clean_last4, exp_mmyy, set_default),
                    )
                    r = cur.fetchone()
                    return PaymentMethodRecord(
                        id=str(r["id"]),
                        user_id=str(r["user_id"]),
                        provider=r["provider"],
                        token=r["token"],
                        payer_ref=r["payer_ref"],
                        method=r["method"],
                        brand=r["brand"],
                        last4=r["last4"],
                        exp_mmyy=r["exp_mmyy"],
                        consent_given=bool(r["consent_given"]),
                        is_default=bool(r["is_default"]),
                        status=r["status"],
                    )

    def _row_to_pm(self, r: dict[str, Any]) -> PaymentMethodRecord:
        return PaymentMethodRecord(
            id=str(r["id"]),
            user_id=str(r["user_id"]),
            provider=r["provider"],
            token=r["token"],
            payer_ref=r["payer_ref"],
            method=r["method"],
            brand=r["brand"],
            last4=r["last4"],
            exp_mmyy=r["exp_mmyy"],
            consent_given=bool(r["consent_given"]),
            is_default=bool(r["is_default"]),
            status=r["status"],
        )

    def list_payment_methods(self, user_id: str) -> list[PaymentMethodRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM payment_methods WHERE user_id = %s AND status = 'active' ORDER BY is_default DESC, created_at DESC",
                (user_id,),
            )
            return [self._row_to_pm(r) for r in cur.fetchall()]

    def get_payment_method(self, payment_method_id: str) -> PaymentMethodRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM payment_methods WHERE id = %s", (payment_method_id,))
            r = cur.fetchone()
            return self._row_to_pm(r) if r else None

    def revoke_payment_method(self, user_id: str, payment_method_id: str) -> PaymentMethodRecord:
        with self._connect() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute(
                        """
                        UPDATE payment_methods
                        SET status = 'revoked', is_default = FALSE
                        WHERE id = %s AND user_id = %s
                        RETURNING *
                        """,
                        (payment_method_id, user_id),
                    )
                    r = cur.fetchone()
                    if not r:
                        raise KeyError(f"Payment method not found: {payment_method_id}")
                    cur.execute(
                        "UPDATE subscriptions SET payment_method_id = NULL WHERE user_id = %s AND payment_method_id = %s",
                        (user_id, payment_method_id),
                    )
                    return self._row_to_pm(r)

    def _row_to_sub(self, r: dict[str, Any]) -> SubscriptionRecord:
        return SubscriptionRecord(
            id=str(r["id"]),
            user_id=str(r["user_id"]),
            plan_id=str(r["plan_id"]),
            payment_method_id=str(r["payment_method_id"]) if r["payment_method_id"] else None,
            currency=r["currency"],
            status=r["status"],
            current_period_start=r["current_period_start"],
            current_period_end=r["current_period_end"],
            cancel_at_period_end=bool(r["cancel_at_period_end"]),
            grace_until=r["grace_until"],
            retry_count=int(r["retry_count"]),
            first_failed_at=r["first_failed_at"],
            next_retry_at=r["next_retry_at"],
            last_invoice_id=str(r["last_invoice_id"]) if r["last_invoice_id"] else None,
        )

    def create_subscription(
        self,
        *,
        user_id: str,
        plan_id: str,
        payment_method_id: str | None,
        currency: str,
        current_period_start: datetime,
        current_period_end: datetime,
        status: str = "active",
    ) -> SubscriptionRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO subscriptions (
                    user_id, plan_id, payment_method_id, currency, status,
                    current_period_start, current_period_end
                ) VALUES (%s, %s, %s, %s, %s, %s, %s)
                RETURNING *
                """,
                (user_id, plan_id, payment_method_id, currency.strip().upper(), status, current_period_start, current_period_end),
            )
            r = cur.fetchone()
            conn.commit()
            return self._row_to_sub(r)

    def get_subscription(self, subscription_id: str) -> SubscriptionRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM subscriptions WHERE id = %s", (subscription_id,))
            r = cur.fetchone()
            return self._row_to_sub(r) if r else None

    def get_subscription_for_user(self, user_id: str) -> SubscriptionRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM subscriptions WHERE user_id = %s ORDER BY created_at DESC LIMIT 1", (user_id,))
            r = cur.fetchone()
            return self._row_to_sub(r) if r else None

    def list_due_subscriptions(self, now: datetime) -> list[SubscriptionRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                SELECT * FROM subscriptions
                WHERE (status = 'active' AND current_period_end <= %s)
                   OR (status = 'past_due' AND (
                        (next_retry_at IS NOT NULL AND next_retry_at <= %s)
                        OR (grace_until IS NOT NULL AND grace_until <= %s)
                   ))
                ORDER BY current_period_end ASC
                """,
                (now, now, now),
            )
            return [self._row_to_sub(r) for r in cur.fetchall()]

    def update_subscription(
        self,
        subscription_id: str,
        *,
        plan_id: str | None = None,
        payment_method_id: str | None = None,
        status: str | None = None,
        current_period_start: datetime | None = None,
        current_period_end: datetime | None = None,
        cancel_at_period_end: bool | None = None,
        grace_until: datetime | None = ...,  # type: ignore[assignment]
        retry_count: int | None = None,
        first_failed_at: datetime | None = ...,  # type: ignore[assignment]
        next_retry_at: datetime | None = ...,  # type: ignore[assignment]
        last_invoice_id: str | None = None,
    ) -> SubscriptionRecord:
        sets: list[str] = ["updated_at = NOW()"]
        vals: list[Any] = []
        if plan_id is not None:
            sets.append("plan_id = %s")
            vals.append(plan_id)
        if payment_method_id is not None:
            sets.append("payment_method_id = %s")
            vals.append(payment_method_id)
        if status is not None:
            sets.append("status = %s")
            vals.append(status)
        if current_period_start is not None:
            sets.append("current_period_start = %s")
            vals.append(current_period_start)
        if current_period_end is not None:
            sets.append("current_period_end = %s")
            vals.append(current_period_end)
        if cancel_at_period_end is not None:
            sets.append("cancel_at_period_end = %s")
            vals.append(cancel_at_period_end)
        if grace_until is not ...:
            sets.append("grace_until = %s")
            vals.append(grace_until)
        if retry_count is not None:
            sets.append("retry_count = %s")
            vals.append(retry_count)
        if first_failed_at is not ...:
            sets.append("first_failed_at = %s")
            vals.append(first_failed_at)
        if next_retry_at is not ...:
            sets.append("next_retry_at = %s")
            vals.append(next_retry_at)
        if last_invoice_id is not None:
            sets.append("last_invoice_id = %s")
            vals.append(last_invoice_id)

        vals.append(subscription_id)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(f"UPDATE subscriptions SET {', '.join(sets)} WHERE id = %s RETURNING *", vals)
            r = cur.fetchone()
            conn.commit()
            if not r:
                raise KeyError(f"Subscription not found: {subscription_id}")
            return self._row_to_sub(r)

    def _row_to_inv(self, r: dict[str, Any]) -> InvoiceRecord:
        return InvoiceRecord(
            id=str(r["id"]),
            invoice_number=r["invoice_number"],
            subscription_id=str(r["subscription_id"]),
            user_id=str(r["user_id"]),
            currency=r["currency"],
            subtotal_minor=int(r["subtotal_minor"]),
            vat_bps=int(r["vat_bps"]),
            vat_minor=int(r["vat_minor"]),
            total_minor=int(r["total_minor"]),
            status=r["status"],
            payment_order_id=r["payment_order_id"],
            gateway_transaction_id=r["gateway_transaction_id"],
            auth_challenge_token=r["auth_challenge_token"],
            auth_challenge_url=r["auth_challenge_url"],
            issued_at=r["issued_at"],
            paid_at=r["paid_at"],
        )

    def create_invoice(
        self,
        *,
        subscription_id: str,
        user_id: str,
        currency: str,
        subtotal_minor: int,
        vat_bps: int,
        issued_at: datetime,
        payment_order_id: str | None = None,
    ) -> InvoiceRecord:
        vat_minor = (subtotal_minor * vat_bps + 5000) // 10000
        total_minor = subtotal_minor + vat_minor
        inv_number = f"INV-{issued_at.strftime('%Y%m%d')}-{uuid.uuid4().hex[:6].upper()}"
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO invoices (
                    invoice_number, subscription_id, user_id, currency,
                    subtotal_minor, vat_bps, vat_minor, total_minor, status,
                    payment_order_id, issued_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, 'open', %s, %s)
                RETURNING *
                """,
                (
                    inv_number,
                    subscription_id,
                    user_id,
                    currency.strip().upper(),
                    subtotal_minor,
                    vat_bps,
                    vat_minor,
                    total_minor,
                    payment_order_id,
                    issued_at,
                ),
            )
            r = cur.fetchone()
            conn.commit()
            return self._row_to_inv(r)

    def update_invoice(
        self,
        invoice_id: str,
        *,
        status: str,
        payment_order_id: str | None = None,
        gateway_transaction_id: str | None = None,
        auth_challenge_token: str | None = None,
        auth_challenge_url: str | None = None,
        paid_at: datetime | None = None,
    ) -> InvoiceRecord:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                UPDATE invoices
                SET status = %s,
                    payment_order_id = COALESCE(%s, payment_order_id),
                    gateway_transaction_id = COALESCE(%s, gateway_transaction_id),
                    auth_challenge_token = COALESCE(%s, auth_challenge_token),
                    auth_challenge_url = COALESCE(%s, auth_challenge_url),
                    paid_at = COALESCE(%s, paid_at)
                WHERE id = %s
                RETURNING *
                """,
                (status, payment_order_id, gateway_transaction_id, auth_challenge_token, auth_challenge_url, paid_at, invoice_id),
            )
            r = cur.fetchone()
            conn.commit()
            if not r:
                raise KeyError(f"Invoice not found: {invoice_id}")
            return self._row_to_inv(r)

    def get_invoice(self, invoice_id: str) -> InvoiceRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM invoices WHERE id = %s", (invoice_id,))
            r = cur.fetchone()
            return self._row_to_inv(r) if r else None

    def get_invoice_by_auth_token(self, auth_token: str) -> InvoiceRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM invoices WHERE auth_challenge_token = %s", (auth_token,))
            r = cur.fetchone()
            return self._row_to_inv(r) if r else None

    def get_invoice_by_order_id(self, order_id: str) -> InvoiceRecord | None:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM invoices WHERE payment_order_id = %s", (order_id,))
            r = cur.fetchone()
            return self._row_to_inv(r) if r else None

    def list_invoices(self, user_id: str) -> list[InvoiceRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM invoices WHERE user_id = %s ORDER BY issued_at DESC", (user_id,))
            return [self._row_to_inv(r) for r in cur.fetchall()]

    def record_notification(
        self,
        *,
        user_id: str,
        subscription_id: str | None,
        notification_type: str,
        recipient_email: str,
        subject: str,
        body: str,
        action_url: str | None = None,
        created_at: datetime | None = None,
    ) -> BillingNotificationRecord:
        ts = created_at or datetime.now(timezone.utc)
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO billing_notifications (
                    user_id, subscription_id, notification_type, recipient_email, subject, body, action_url, created_at
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s)
                RETURNING *
                """,
                (user_id, subscription_id, notification_type, recipient_email, subject, body, action_url, ts),
            )
            r = cur.fetchone()
            conn.commit()
            return BillingNotificationRecord(
                id=str(r["id"]),
                user_id=str(r["user_id"]),
                subscription_id=str(r["subscription_id"]) if r["subscription_id"] else None,
                notification_type=r["notification_type"],
                recipient_email=r["recipient_email"],
                subject=r["subject"],
                body=r["body"],
                action_url=r["action_url"],
                created_at=r["created_at"],
            )

    def list_notifications(self, user_id: str) -> list[BillingNotificationRecord]:
        with self._connect() as conn, conn.cursor() as cur:
            cur.execute("SELECT * FROM billing_notifications WHERE user_id = %s ORDER BY created_at DESC", (user_id,))
            return [
                BillingNotificationRecord(
                    id=str(r["id"]),
                    user_id=str(r["user_id"]),
                    subscription_id=str(r["subscription_id"]) if r["subscription_id"] else None,
                    notification_type=r["notification_type"],
                    recipient_email=r["recipient_email"],
                    subject=r["subject"],
                    body=r["body"],
                    action_url=r["action_url"],
                    created_at=r["created_at"],
                )
                for r in cur.fetchall()
            ]
