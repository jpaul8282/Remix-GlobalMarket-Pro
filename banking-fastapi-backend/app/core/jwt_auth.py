from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
from dataclasses import dataclass
from typing import Any


class JwtVerificationError(Exception):
    """Raised when a Supabase JWT fails format, signature, audience, or expiration verification."""


@dataclass(frozen=True)
class SupabasePrincipal:
    user_id: str
    role: str = "authenticated"
    email: str | None = None
    aal: str = "aal1"
    session_id: str | None = None

    @property
    def is_step_up_aal2(self) -> bool:
        return self.aal.lower() == "aal2"


def _b64url_decode(segment: str) -> bytes:
    pad = "=" * (-len(segment) % 4)
    try:
        return base64.urlsafe_b64decode(segment + pad)
    except Exception as exc:
        raise JwtVerificationError("Invalid base64url segment in JWT") from exc


def _b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def create_supabase_jwt(
    *,
    user_id: str,
    jwt_secret: str,
    email: str | None = None,
    role: str = "authenticated",
    audience: str = "authenticated",
    aal: str = "aal1",
    mfa: bool | None = None,
    expires_in_seconds: int = 3600,
    now_epoch: int | None = None,
) -> str:
    """Sign a Supabase-compatible HS256 JWT (for sandbox & automated test suites)."""
    now = int(now_epoch if now_epoch is not None else time.time())
    effective_aal = "aal2" if (mfa is True or aal.lower() == "aal2") else aal
    header = {"alg": "HS256", "typ": "JWT"}
    payload: dict[str, Any] = {
        "sub": user_id,
        "role": role,
        "aud": audience,
        "aal": effective_aal,
        "iat": now,
        "exp": now + expires_in_seconds,
    }
    if mfa is not None:
        payload["mfa"] = bool(mfa)
    if email:
        payload["email"] = email

    h_b64 = _b64url_encode(json.dumps(header, separators=(",", ":")).encode("utf-8"))
    p_b64 = _b64url_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    signing_input = f"{h_b64}.{p_b64}".encode("ascii")
    sig = hmac.new(jwt_secret.encode("utf-8"), signing_input, hashlib.sha256).digest()
    return f"{h_b64}.{p_b64}.{_b64url_encode(sig)}"


def verify_supabase_jwt(
    token: str,
    *,
    jwt_secret: str,
    expected_audience: str = "authenticated",
    leeway_seconds: int = 30,
    now_epoch: int | None = None,
) -> SupabasePrincipal:
    """Verify a Supabase Auth HS256 JWT in constant time and return the authenticated principal."""
    if not jwt_secret:
        raise JwtVerificationError("SUPABASE_JWT_SECRET is not configured")
    clean = (token or "").strip()
    parts = clean.split(".")
    if len(parts) != 3:
        raise JwtVerificationError("Malformed JWT structure")

    header_b64, payload_b64, sig_b64 = parts
    try:
        header = json.loads(_b64url_decode(header_b64).decode("utf-8"))
        payload = json.loads(_b64url_decode(payload_b64).decode("utf-8"))
    except JwtVerificationError:
        raise
    except Exception as exc:
        raise JwtVerificationError("Malformed JSON in JWT header/payload") from exc

    if str(header.get("alg", "")).upper() != "HS256":
        raise JwtVerificationError(f"Unsupported JWT algorithm: {header.get('alg')}")

    signing_input = f"{header_b64}.{payload_b64}".encode("ascii")
    expected_sig = hmac.new(jwt_secret.encode("utf-8"), signing_input, hashlib.sha256).digest()
    actual_sig = _b64url_decode(sig_b64)
    if not hmac.compare_digest(expected_sig, actual_sig):
        raise JwtVerificationError("Invalid JWT signature")

    now = int(now_epoch if now_epoch is not None else time.time())
    exp = payload.get("exp")
    if exp is None or now > int(exp) + leeway_seconds:
        raise JwtVerificationError("JWT token has expired")

    nbf = payload.get("nbf")
    if nbf is not None and now + leeway_seconds < int(nbf):
        raise JwtVerificationError("JWT token is not yet valid")

    if expected_audience:
        aud = payload.get("aud")
        aud_list = aud if isinstance(aud, list) else [aud]
        if expected_audience not in aud_list:
            raise JwtVerificationError(f"Invalid JWT audience: {aud!r}")

    sub = str(payload.get("sub") or "").strip()
    if not sub:
        raise JwtVerificationError("Missing 'sub' claim in JWT")

    raw_aal = str(payload.get("aal") or "aal1")
    amr = payload.get("amr") or []
    amr_methods = {
        str(item.get("method") if isinstance(item, dict) else item).lower()
        for item in (amr if isinstance(amr, list) else [])
    }
    if payload.get("mfa") is True or "mfa" in amr_methods or "totp" in amr_methods:
        raw_aal = "aal2"

    return SupabasePrincipal(
        user_id=sub,
        role=str(payload.get("role") or "authenticated"),
        email=str(payload["email"]) if payload.get("email") else None,
        aal=raw_aal,
        session_id=str(payload["session_id"]) if payload.get("session_id") else None,
    )


def extract_bearer_token(authorization: str | None) -> str | None:
    if not authorization:
        return None
    parts = authorization.strip().split(" ", 1)
    if len(parts) != 2 or parts[0].lower() != "bearer":
        raise JwtVerificationError("Authorization header must use Bearer scheme")
    return parts[1].strip()
