from __future__ import annotations

import hashlib
import hmac
from datetime import datetime, timezone
from typing import Any, Mapping

from app.providers.base import SignatureVerificationError
from app.providers.globalpayments.mapping import GPAPI_FIELDS, HPP_FIELDS


def _digest_hex(value: str, algorithm: str) -> str:
    alg = algorithm.strip().lower()
    encoded = value.encode("utf-8")
    if alg == "sha256":
        return hashlib.sha256(encoded).hexdigest()
    if alg == "sha1":
        return hashlib.sha1(encoded).hexdigest()
    raise ValueError(f"Unsupported Global Payments hash algorithm: {algorithm}")


def format_gp_timestamp(dt: datetime | None = None) -> str:
    """Format UTC timestamp in Global Payments HPP YYYYMMDDHHMMSS format."""
    target = (dt or datetime.now(timezone.utc)).astimezone(timezone.utc)
    return target.strftime("%Y%m%d%H%M%S")


def validate_timestamp_window(
    timestamp_str: str,
    *,
    tolerance_seconds: int = 300,
    now: datetime | None = None,
) -> datetime:
    """Validate GP HPP timestamp (YYYYMMDDHHMMSS UTC) is within tolerance window to stop replay/stale requests."""
    raw = (timestamp_str or "").strip()
    if len(raw) != 14 or not raw.isdigit():
        raise SignatureVerificationError("Invalid Global Payments timestamp format")
    try:
        parsed = datetime.strptime(raw, "%Y%m%d%H%M%S").replace(tzinfo=timezone.utc)
    except ValueError as exc:
        raise SignatureVerificationError("Unparseable Global Payments timestamp") from exc

    reference_now = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    delta = abs((reference_now - parsed).total_seconds())
    if delta > tolerance_seconds:
        raise SignatureVerificationError(
            f"Global Payments timestamp outside allowed {tolerance_seconds}s window"
        )
    return parsed


def compute_hpp_request_signature(
    *,
    timestamp: str,
    merchant_id: str,
    order_id: str,
    amount: str,
    currency: str,
    shared_secret: str,
    algorithm: str = "sha256",
) -> str:
    """Compute Global Payments HPP outbound request signature:
    stage1 = hash(f"{timestamp}.{merchant_id}.{order_id}.{amount}.{currency}")
    final  = hash(f"{stage1}.{shared_secret}")
    """
    if not shared_secret:
        raise SignatureVerificationError("GP_SHARED_SECRET is not configured")
    stage1 = _digest_hex(f"{timestamp}.{merchant_id}.{order_id}.{amount}.{currency}", algorithm)
    return _digest_hex(f"{stage1}.{shared_secret}", algorithm)


def compute_hpp_response_signature(
    *,
    timestamp: str,
    merchant_id: str,
    order_id: str,
    result: str,
    message: str,
    pasref: str,
    authcode: str,
    shared_secret: str,
    algorithm: str = "sha256",
) -> str:
    """Compute Global Payments HPP inbound response/Status Update URL signature:
    stage1 = hash(f"{timestamp}.{merchant_id}.{order_id}.{result}.{message}.{pasref}.{authcode}")
    final  = hash(f"{stage1}.{shared_secret}")
    """
    if not shared_secret:
        raise SignatureVerificationError("GP_SHARED_SECRET is not configured")
    stage1 = _digest_hex(
        f"{timestamp}.{merchant_id}.{order_id}.{result}.{message}.{pasref}.{authcode}",
        algorithm,
    )
    return _digest_hex(f"{stage1}.{shared_secret}", algorithm)


def verify_hpp_callback_signature(
    payload: Mapping[str, Any],
    *,
    shared_secret: str,
    expected_merchant_id: str | None = None,
    algorithm: str = "sha256",
    tolerance_seconds: int = 300,
    now: datetime | None = None,
) -> str:
    """Verify HPP callback signature (constant-time) and timestamp window.

    Returns the normalized signature field algorithm used ("sha256" or "sha1").
    """
    timestamp = str(payload.get(HPP_FIELDS.timestamp, "") or "")
    validate_timestamp_window(timestamp, tolerance_seconds=tolerance_seconds, now=now)

    merchant_id = str(payload.get(HPP_FIELDS.merchant_id, "") or "")
    if expected_merchant_id and not hmac.compare_digest(merchant_id, expected_merchant_id):
        raise SignatureVerificationError("Merchant ID mismatch on Global Payments callback")

    order_id = str(payload.get(HPP_FIELDS.order_id, "") or "")
    result = str(payload.get(HPP_FIELDS.result, "") or "")
    message = str(payload.get(HPP_FIELDS.message, "") or "")
    pasref = str(payload.get(HPP_FIELDS.pasref, "") or "")
    authcode = str(payload.get(HPP_FIELDS.authcode, "") or "")

    provided_sig = ""
    chosen_alg = algorithm.strip().lower()
    if payload.get(HPP_FIELDS.signature_sha256):
        provided_sig = str(payload[HPP_FIELDS.signature_sha256]).strip().lower()
        chosen_alg = "sha256"
    elif payload.get(HPP_FIELDS.signature_sha1):
        provided_sig = str(payload[HPP_FIELDS.signature_sha1]).strip().lower()
        chosen_alg = "sha1"

    if not provided_sig:
        raise SignatureVerificationError("Missing Global Payments callback signature")

    if chosen_alg != algorithm.strip().lower():
        raise SignatureVerificationError(
            f"Callback used unexpected hash field ({chosen_alg}) when {algorithm} is configured"
        )

    expected_sig = compute_hpp_response_signature(
        timestamp=timestamp,
        merchant_id=merchant_id,
        order_id=order_id,
        result=result,
        message=message,
        pasref=pasref,
        authcode=authcode,
        shared_secret=shared_secret,
        algorithm=chosen_alg,
    ).lower()

    if not hmac.compare_digest(provided_sig, expected_sig):
        raise SignatureVerificationError("Invalid Global Payments HPP digital signature")

    return chosen_alg


def compute_gpapi_webhook_signature(raw_body: bytes, app_key: str) -> str:
    """Compute GP-API HMAC-SHA512 signature over raw JSON webhook body."""
    if not app_key:
        raise SignatureVerificationError("GP_APP_KEY is not configured")
    return hmac.new(app_key.encode("utf-8"), raw_body, hashlib.sha512).hexdigest()


def verify_gpapi_webhook_signature(
    *,
    raw_body: bytes,
    headers: Mapping[str, str],
    app_key: str,
) -> None:
    """Verify GP-API webhook X-GP-Signature header in constant time."""
    lowered = {k.lower(): v for k, v in headers.items()}
    provided = lowered.get(GPAPI_FIELDS.signature_header.lower(), "").strip().lower()
    if not provided:
        raise SignatureVerificationError("Missing X-GP-Signature header")

    expected_sha512 = compute_gpapi_webhook_signature(raw_body, app_key).lower()
    if hmac.compare_digest(provided, expected_sha512):
        return
    # Also allow SHA-512(raw_body + app_key) format used by some GP-API webhook configs
    alt_expected = hashlib.sha512(raw_body + app_key.encode("utf-8")).hexdigest().lower()
    if hmac.compare_digest(provided, alt_expected):
        return
    raise SignatureVerificationError("Invalid GP-API webhook signature")
