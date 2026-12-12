from __future__ import annotations

from typing import Any, Mapping

REDACTED_MARKER = "[REDACTED]"

SENSITIVE_KEYS_EXACT = {
    "sha1hash",
    "sha256hash",
    "hash",
    "shared_secret",
    "gp_shared_secret",
    "app_key",
    "gp_app_key",
    "secret",
    "x-gp-signature",
    "authorization",
    "stripe-signature",
    "card_number",
    "cardnumber",
    "pan",
    "cvn",
    "cvv",
    "cvc",
    "expiry",
    "expdate",
    "pmt_ref",
    "payer_ref",
    "saved_pmt_ref",
    "saved_payer_ref",
    "hpp_customer_email",
    "hpp_billing_street1",
    "hpp_billing_street2",
    "hpp_shipping_street1",
    "payer_email",
    "email",
    "cardholder_name",
    "card_holder",
    "account_number",
    "iban",
}

SENSITIVE_SUBSTRINGS = (
    "secret",
    "hash",
    "signature",
    "token",
    "password",
    "card_num",
    "cvv",
    "cvn",
    "pan",
    "email",
    "iban",
)


def mask_secret(value: str, visible_tail: int = 4) -> str:
    if not value:
        return ""
    if len(value) <= visible_tail:
        return "*" * len(value)
    return f"***{value[-visible_tail:]}"


def _is_sensitive_key(key: str) -> bool:
    norm = key.strip().lower()
    if norm in SENSITIVE_KEYS_EXACT:
        return True
    return any(sub in norm for sub in SENSITIVE_SUBSTRINGS)


def redact_value(value: Any) -> Any:
    if isinstance(value, Mapping):
        return redact_payload(value)
    if isinstance(value, list):
        return [redact_value(item) for item in value]
    return value


def redact_payload(payload: Mapping[str, Any]) -> dict[str, Any]:
    """Deep-copy payload while redacting hashes, secrets, tokens, and personal data."""
    sanitized: dict[str, Any] = {}
    for key, value in payload.items():
        key_str = str(key)
        key_lower = key_str.strip().lower()
        if key_lower in {"saved_pmt_digits", "last4"} and isinstance(value, str):
            sanitized[key_str] = mask_secret(value, visible_tail=4)
        elif _is_sensitive_key(key_str):
            sanitized[key_str] = REDACTED_MARKER
        else:
            sanitized[key_str] = redact_value(value)
    return sanitized


def redact_headers(headers: Mapping[str, str]) -> dict[str, str]:
    sanitized: dict[str, str] = {}
    for key, value in headers.items():
        if _is_sensitive_key(key):
            sanitized[key] = REDACTED_MARKER
        else:
            sanitized[key] = value
    return sanitized
