from __future__ import annotations

import threading
import time
from collections import deque


class RateLimitExceededError(Exception):
    """Raised when client or user exceeds payment endpoint rate limit."""


class StepUpRequiredError(Exception):
    """Raised when an operation exceeds the EUR 500 threshold without step-up 2FA."""


class InMemoryRateLimiter:
    """Sliding-window rate limiter for payment & webhook endpoints."""

    def __init__(self, *, max_requests: int = 20, window_seconds: int = 60) -> None:
        self.max_requests = max_requests
        self.window_seconds = window_seconds
        self._buckets: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def check(self, key: str, *, now: float | None = None) -> None:
        ts = now if now is not None else time.monotonic()
        cutoff = ts - self.window_seconds
        with self._lock:
            bucket = self._buckets.setdefault(key, deque())
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            if len(bucket) >= self.max_requests:
                raise RateLimitExceededError(
                    f"Rate limit exceeded ({self.max_requests} requests per {self.window_seconds}s)"
                )
            bucket.append(ts)


# Rough static reference EUR multipliers used ONLY for conservative step-up 2FA threshold checks
# when currency != EUR (never used as an FX quote; real FX quotes live in Phase 5).
CONSERVATIVE_EUR_EQUIV_NUMERATOR = {
    "EUR": 1.0,
    "USD": 0.95,
    "GBP": 1.20,
    "CHF": 1.06,
    "JPY": 0.65,   # 100 JPY -> ~0.65 EUR (in minor-to-minor scaled below)
    "KWD": 0.30,   # 1000 minor = 1 KWD (~3 EUR) -> 0.003 EUR per minor
}


def requires_step_up_2fa(
    *,
    amount_minor: int,
    currency: str,
    minor_unit_decimals: dict[str, int],
    threshold_eur_minor: int = 50_000,
) -> bool:
    code = currency.strip().upper()
    decimals = minor_unit_decimals.get(code, 2)
    major_amount = amount_minor / (10 ** decimals)
    if code == "EUR":
        eur_minor_equiv = amount_minor
    elif code == "GBP":
        eur_minor_equiv = int(major_amount * 120)
    elif code == "USD":
        eur_minor_equiv = int(major_amount * 95)
    elif code == "JPY":
        eur_minor_equiv = int(major_amount * 0.65)
    elif code == "KWD":
        eur_minor_equiv = int(major_amount * 300)
    else:
        eur_minor_equiv = int(major_amount * 100)
    return eur_minor_equiv > threshold_eur_minor


def enforce_step_up_2fa(
    *,
    amount_minor: int,
    currency: str,
    minor_unit_decimals: dict[str, int],
    threshold_eur_minor: int,
    step_up_verified: bool,
) -> None:
    if (
        requires_step_up_2fa(
            amount_minor=amount_minor,
            currency=currency,
            minor_unit_decimals=minor_unit_decimals,
            threshold_eur_minor=threshold_eur_minor,
        )
        and not step_up_verified
    ):
        raise StepUpRequiredError(
            "step_up_required: Step-up 2FA verification is required for payment amounts above EUR 500"
        )
