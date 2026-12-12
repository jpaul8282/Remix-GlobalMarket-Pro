from __future__ import annotations

import hashlib
import hmac
from datetime import datetime, timezone
from typing import Mapping

from app.providers.base import SignatureVerificationError


def _parse_stripe_signature_header(header_value: str) -> tuple[int, list[str]]:
    if not header_value or not header_value.strip():
        raise SignatureVerificationError("Missing Stripe-Signature header")

    timestamp_int: int | None = None
    signatures: list[str] = []
    for part in header_value.split(","):
        if "=" not in part:
            continue
        k, v = part.split("=", 1)
        key = k.strip()
        val = v.strip()
        if key == "t":
            try:
                timestamp_int = int(val)
            except ValueError as exc:
                raise SignatureVerificationError("Invalid timestamp in Stripe-Signature header") from exc
        elif key == "v1" and val:
            signatures.append(val)

    if timestamp_int is None or not signatures:
        raise SignatureVerificationError("Malformed Stripe-Signature header")
    return timestamp_int, signatures


def compute_stripe_webhook_signature(
    *,
    raw_body: bytes | str,
    timestamp: int,
    webhook_secret: str,
) -> str:
    if not webhook_secret:
        raise SignatureVerificationError("STRIPE_WEBHOOK_SECRET is not configured")
    body_str = raw_body.decode("utf-8") if isinstance(raw_body, bytes) else raw_body
    signed_payload = f"{timestamp}.{body_str}".encode("utf-8")
    digest = hmac.new(webhook_secret.encode("utf-8"), signed_payload, hashlib.sha256).hexdigest()
    return f"t={timestamp},v1={digest}"


def verify_stripe_webhook_signature(
    *,
    raw_body: bytes,
    headers: Mapping[str, str],
    webhook_secret: str,
    tolerance_seconds: int = 300,
    now: datetime | None = None,
) -> int:
    if not webhook_secret:
        raise SignatureVerificationError("STRIPE_WEBHOOK_SECRET is not configured")

    normalized = {k.lower(): v for k, v in headers.items()}
    sig_header = normalized.get("stripe-signature", "")
    ts_int, v1_sigs = _parse_stripe_signature_header(sig_header)

    current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    now_epoch = int(current.timestamp())
    if abs(now_epoch - ts_int) > tolerance_seconds:
        raise SignatureVerificationError(
            f"Stripe webhook timestamp outside allowed {tolerance_seconds}s window"
        )

    expected = hmac.new(
        webhook_secret.encode("utf-8"),
        f"{ts_int}.{raw_body.decode('utf-8')}".encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()

    if not any(hmac.compare_digest(expected, candidate.lower()) for candidate in v1_sigs):
        raise SignatureVerificationError("Invalid Stripe webhook signature")
    return ts_int


def compute_stripe_return_signature(
    *,
    order_id: str,
    session_id: str,
    timestamp: int,
    webhook_secret: str,
) -> str:
    if not webhook_secret:
        raise SignatureVerificationError("STRIPE_WEBHOOK_SECRET is not configured")
    canonical = f"{timestamp}.{order_id}.{session_id}".encode("utf-8")
    return hmac.new(webhook_secret.encode("utf-8"), canonical, hashlib.sha256).hexdigest()


def verify_stripe_return_signature(
    payload: Mapping[str, object],
    *,
    webhook_secret: str,
    tolerance_seconds: int = 300,
    now: datetime | None = None,
) -> int:
    order_id = str(payload.get("order_id", "") or "").strip()
    session_id = str(payload.get("session_id", "") or "").strip()
    ts_raw = str(payload.get("timestamp", "") or "").strip()
    provided_sig = str(payload.get("signature", "") or "").strip().lower()
    if not order_id or not ts_raw or not provided_sig:
        raise SignatureVerificationError("Missing order_id, timestamp, or signature on Stripe return")

    try:
        ts_int = int(ts_raw)
    except ValueError as exc:
        raise SignatureVerificationError("Invalid Stripe return timestamp") from exc

    current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    if abs(int(current.timestamp()) - ts_int) > tolerance_seconds:
        raise SignatureVerificationError("Stripe customer return timestamp outside tolerance window")

    expected = compute_stripe_return_signature(
        order_id=order_id,
        session_id=session_id,
        timestamp=ts_int,
        webhook_secret=webhook_secret,
    )
    if not hmac.compare_digest(expected, provided_sig):
        raise SignatureVerificationError("Invalid Stripe customer return signature")
    return ts_int
