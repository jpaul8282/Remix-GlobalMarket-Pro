from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping


@dataclass(frozen=True)
class HppFieldNames:
    """Exact Global Payments Ecommerce / Realex HPP form field names isolated in one place."""

    # Outbound request fields
    merchant_id: str = "MERCHANT_ID"
    account: str = "ACCOUNT"
    order_id: str = "ORDER_ID"
    amount: str = "AMOUNT"
    currency: str = "CURRENCY"
    timestamp: str = "TIMESTAMP"
    auto_settle_flag: str = "AUTO_SETTLE_FLAG"
    hpp_version: str = "HPP_VERSION"
    hpp_lang: str = "HPP_LANG"
    response_url: str = "MERCHANT_RESPONSE_URL"
    status_url: str = "HPP_TX_STATUS_URL"
    pm_methods: str = "PM_METHODS"
    signature_sha256: str = "SHA256HASH"
    signature_sha1: str = "SHA1HASH"

    # Card storage / recurring CIT flags
    card_storage_enable: str = "CARD_STORAGE_ENABLE"
    offer_save_card: str = "OFFER_SAVE_CARD"
    payer_exist: str = "PAYER_EXIST"
    payer_ref: str = "PAYER_REF"
    pmt_ref: str = "PMT_REF"
    challenge_indicator: str = "HPP_CHALLENGE_REQUEST_INDICATOR"
    stored_credential_type: str = "HPP_STORED_CREDENTIAL_TYPE"
    stored_credential_initiator: str = "HPP_STORED_CREDENTIAL_INITIATOR"
    stored_credential_sequence: str = "HPP_STORED_CREDENTIAL_SEQUENCE"

    # Inbound response / Status Update URL fields
    result: str = "RESULT"
    message: str = "MESSAGE"
    pasref: str = "PASREF"
    authcode: str = "AUTHCODE"
    payment_method: str = "PAYMENTMETHOD"
    batch_id: str = "BATCHID"
    cavv: str = "CAVV"
    eci: str = "ECI"
    saved_pmt_ref: str = "SAVED_PMT_REF"
    saved_payer_ref: str = "SAVED_PAYER_REF"
    saved_pmt_type: str = "SAVED_PMT_TYPE"
    saved_pmt_digits: str = "SAVED_PMT_DIGITS"
    saved_pmt_expdate: str = "SAVED_PMT_EXPDATE"
    saved_pmt_name: str = "SAVED_PMT_NAME"


@dataclass(frozen=True)
class GpApiFieldNames:
    """Exact GP-API (Hosted Fields / REST v1) JSON & header field names isolated for quick doc verification."""

    signature_header: str = "X-GP-Signature"
    idempotency_header: str = "X-GP-Idempotency"
    version_header: str = "X-GP-Version"
    api_version: str = "2021-03-22"

    # Transaction & webhook fields
    id_field: str = "id"
    reference_field: str = "reference"
    status_field: str = "status"
    amount_field: str = "amount"
    currency_field: str = "currency"
    timestamp_field: str = "time_created"
    payment_method_field: str = "payment_method"
    notifications_field: str = "notifications"
    return_url_field: str = "return_url"
    status_url_field: str = "status_url"
    action_field: str = "action"
    result_code_field: str = "result_code"


HPP_FIELDS = HppFieldNames()
GPAPI_FIELDS = GpApiFieldNames()

# Mapping between canonical method IDs and Global Payments HPP PM_METHODS values.
METHOD_TO_GP_PM_METHODS: dict[str, str] = {
    "card": "cards",
    "ideal": "ideal",
    "applepay": "applepay",
    "googlepay": "googlepay",
    "sepa_debit": "sepa",
    "bancontact": "bancontact",
}

# Canonical status normalization for HPP result codes & GP-API statuses.
HPP_SUCCESS_RESULTS = {"00"}
HPP_REQUIRES_ACTION_RESULTS = {"01", "110", "3DS_REQUIRED"}
HPP_PENDING_RESULTS = {"PENDING", "PROCESSING"}


def map_hpp_result_to_status(result_code: str, message: str = "") -> str:
    code = (result_code or "").strip().upper()
    msg_lower = (message or "").strip().lower()
    if code in HPP_SUCCESS_RESULTS:
        return "success"
    if code in HPP_REQUIRES_ACTION_RESULTS or "3d" in msg_lower or "challenge" in msg_lower:
        return "requires_action"
    if code in HPP_PENDING_RESULTS:
        return "pending"
    if "chargeback" in msg_lower or "dispute" in msg_lower:
        return "disputed"
    return "failed"


def map_gpapi_status(status: str) -> str:
    norm = (status or "").strip().upper()
    if norm in {"CAPTURED", "SETTLED", "SUCCESS", "VERIFIED", "FUNDED"}:
        return "success"
    if norm in {"PENDING", "INITIATED", "PREAUTHORIZED", "AUTHORIZED"}:
        return "pending"
    if norm in {"CHALLENGE_REQUIRED", "REQUIRES_ACTION"}:
        return "requires_action"
    if norm in {"DISPUTED", "CHARGEBACK"}:
        return "disputed"
    return "failed"


def format_gateway_amount(amount_minor: int, currency: str, minor_unit_decimals: Mapping[str, int]) -> str:
    """Convert integer minor units into the gateway string amount using currency decimal metadata.

    Global Payments HPP expects integer minor units as a string (e.g. EUR 10.50 -> "1050",
    JPY 1500 -> "1500", KWD 1.500 -> "1500"). We validate the decimal precision table so
    zero-decimal and three-decimal currencies stay explicit and consistent.
    """
    code = currency.strip().upper()
    if code not in minor_unit_decimals:
        raise ValueError(f"Unsupported currency decimals configuration for {code}")
    if not isinstance(amount_minor, int) or amount_minor <= 0:
        raise ValueError("amount_minor must be a positive integer")
    return str(amount_minor)


def parse_gateway_amount(raw_amount: Any, currency: str, minor_unit_decimals: Mapping[str, int]) -> int | None:
    if raw_amount is None or str(raw_amount).strip() == "":
        return None
    code = currency.strip().upper()
    if code not in minor_unit_decimals:
        raise ValueError(f"Unsupported currency decimals configuration for {code}")
    text = str(raw_amount).strip()
    if text.isdigit():
        return int(text)
    raise ValueError(f"Gateway amount must be integer minor units string, got: {raw_amount!r}")


def extract_hpp_saved_payment_method(payload: Mapping[str, Any]) -> dict[str, Any] | None:
    pmt_ref = str(payload.get(HPP_FIELDS.saved_pmt_ref, "") or "").strip()
    payer_ref = str(payload.get(HPP_FIELDS.saved_payer_ref, "") or "").strip()
    if not pmt_ref:
        return None
    raw_digits = str(payload.get(HPP_FIELDS.saved_pmt_digits, "") or "").strip()
    last4 = raw_digits[-4:] if len(raw_digits) >= 4 else raw_digits
    return {
        "token": pmt_ref,
        "payer_ref": payer_ref,
        "brand": str(payload.get(HPP_FIELDS.saved_pmt_type, "CARD") or "CARD").upper(),
        "last4": last4,
        "exp_mmyy": str(payload.get(HPP_FIELDS.saved_pmt_expdate, "") or "").strip(),
    }
