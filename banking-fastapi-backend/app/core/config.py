from __future__ import annotations

import json
import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class CurrencyMethodRule:
    min_amount_minor: int
    max_amount_minor: int
    enabled_methods: tuple[str, ...]
    recurring_methods: tuple[str, ...]


@dataclass(frozen=True)
class GlobalPaymentsConfig:
    environment: str = "sandbox"
    integration_style: str = "hpp"  # "hpp" | "hosted_fields"
    merchant_id: str = ""
    account: str = "internet"
    shared_secret: str = ""
    app_id: str = ""
    app_key: str = ""
    response_url: str = ""
    status_url: str = ""
    base_url: str = "https://pay.sandbox.realexpayments.com/pay"
    gpapi_base_url: str = "https://apis.sandbox.globalpay.com/ucp"
    signature_algorithm: str = "sha256"  # "sha256" | "sha1"
    timestamp_tolerance_seconds: int = 300
    webhook_allowed_ips: tuple[str, ...] = ()
    ideal_recurring_enabled: bool = False
    minor_unit_decimals: dict[str, int] = field(default_factory=dict)
    currency_rules: dict[str, CurrencyMethodRule] = field(default_factory=dict)


@dataclass(frozen=True)
class StripeConfig:
    secret_key: str = ""
    webhook_secret: str = ""
    base_url: str = "https://api.stripe.com/v1"
    checkout_base_url: str = "https://checkout.stripe.com/c/pay"
    success_url: str = "https://api.sandbox.example.com/payments/stripe/response"
    cancel_url: str = "https://api.sandbox.example.com/payments/stripe/response?canceled=true"
    timestamp_tolerance_seconds: int = 300
    webhook_allowed_ips: tuple[str, ...] = ()
    ideal_recurring_enabled: bool = False
    minor_unit_decimals: dict[str, int] = field(default_factory=dict)
    currency_rules: dict[str, CurrencyMethodRule] = field(default_factory=dict)


@dataclass(frozen=True)
class Settings:
    payment_provider: str
    database_url: str
    supabase_url: str
    supabase_service_role_key: str
    step_up_2fa_threshold_eur_minor: int
    globalpayments: GlobalPaymentsConfig
    stripe: StripeConfig = field(default_factory=StripeConfig)
    supabase_jwt_secret: str = ""
    supabase_jwt_audience: str = "authenticated"


def _load_methods_config(config_path: Path) -> tuple[dict[str, int], dict[str, CurrencyMethodRule]]:
    if not config_path.exists():
        return (
            {"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3},
            {
                "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
                "USD": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
                "GBP": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
            },
        )
    raw: dict[str, Any] = json.loads(config_path.read_text(encoding="utf-8"))
    decimals = {str(k).upper(): int(v) for k, v in raw.get("minor_unit_decimals", {}).items()}
    rules: dict[str, CurrencyMethodRule] = {}
    for code, entry in raw.get("currencies", {}).items():
        rules[str(code).upper()] = CurrencyMethodRule(
            min_amount_minor=int(entry.get("min_amount_minor", 100)),
            max_amount_minor=int(entry.get("max_amount_minor", 1_000_000)),
            enabled_methods=tuple(str(m).lower() for m in entry.get("enabled_methods", ["card"])),
            recurring_methods=tuple(str(m).lower() for m in entry.get("recurring_methods", ["card"])),
        )
    return decimals, rules


def load_settings(base_dir: Path | None = None) -> Settings:
    root = base_dir or Path(__file__).resolve().parents[2]
    config_rel = os.getenv("GP_METHODS_CONFIG_PATH", "config/gp_methods.json")
    config_path = Path(config_rel)
    if not config_path.is_absolute():
        config_path = root / config_path
    decimals, rules = _load_methods_config(config_path)

    allowed_ips_raw = os.getenv("GP_WEBHOOK_ALLOWED_IPS", "")
    allowed_ips = tuple(ip.strip() for ip in allowed_ips_raw.split(",") if ip.strip())

    gp_env = os.getenv("GP_ENVIRONMENT", "sandbox").strip().lower()
    if gp_env not in {"sandbox", "production"}:
        raise ValueError(f"Unsupported GP_ENVIRONMENT: {gp_env}")

    integration_style = os.getenv("GP_INTEGRATION_STYLE", "hpp").strip().lower()
    if integration_style not in {"hpp", "hosted_fields"}:
        raise ValueError(f"Unsupported GP_INTEGRATION_STYLE: {integration_style}")

    sig_alg = os.getenv("GP_SIGNATURE_ALGORITHM", "sha256").strip().lower()
    if sig_alg not in {"sha256", "sha1"}:
        raise ValueError(f"Unsupported GP_SIGNATURE_ALGORITHM: {sig_alg}")

    gp_config = GlobalPaymentsConfig(
        environment=gp_env,
        integration_style=integration_style,
        merchant_id=os.getenv("GP_MERCHANT_ID", ""),
        account=os.getenv("GP_ACCOUNT", "internet"),
        shared_secret=os.getenv("GP_SHARED_SECRET", ""),
        app_id=os.getenv("GP_APP_ID", ""),
        app_key=os.getenv("GP_APP_KEY", ""),
        response_url=os.getenv("GP_RESPONSE_URL", ""),
        status_url=os.getenv("GP_STATUS_URL", ""),
        base_url=os.getenv("GP_BASE_URL", "https://pay.sandbox.realexpayments.com/pay"),
        gpapi_base_url=os.getenv("GP_GPAPI_BASE_URL", "https://apis.sandbox.globalpay.com/ucp"),
        signature_algorithm=sig_alg,
        timestamp_tolerance_seconds=int(os.getenv("GP_TIMESTAMP_TOLERANCE_SECONDS", "300")),
        webhook_allowed_ips=allowed_ips,
        ideal_recurring_enabled=os.getenv("GP_IDEAL_RECURRING", "false").strip().lower() == "true",
        minor_unit_decimals=decimals,
        currency_rules=rules,
    )

    stripe_ips_raw = os.getenv("STRIPE_WEBHOOK_ALLOWED_IPS", "")
    stripe_ips = tuple(ip.strip() for ip in stripe_ips_raw.split(",") if ip.strip())
    stripe_config = StripeConfig(
        secret_key=os.getenv("STRIPE_SECRET_KEY", ""),
        webhook_secret=os.getenv("STRIPE_WEBHOOK_SECRET", ""),
        base_url=os.getenv("STRIPE_BASE_URL", "https://api.stripe.com/v1"),
        checkout_base_url=os.getenv("STRIPE_CHECKOUT_BASE_URL", "https://checkout.stripe.com/c/pay"),
        success_url=os.getenv(
            "STRIPE_SUCCESS_URL",
            "https://api.sandbox.example.com/payments/stripe/response",
        ),
        cancel_url=os.getenv(
            "STRIPE_CANCEL_URL",
            "https://api.sandbox.example.com/payments/stripe/response?canceled=true",
        ),
        timestamp_tolerance_seconds=int(os.getenv("STRIPE_TIMESTAMP_TOLERANCE_SECONDS", "300")),
        webhook_allowed_ips=stripe_ips,
        ideal_recurring_enabled=os.getenv("GP_IDEAL_RECURRING", "false").strip().lower() == "true",
        minor_unit_decimals=decimals,
        currency_rules=rules,
    )

    provider = os.getenv("PAYMENT_PROVIDER", "globalpayments").strip().lower()
    if provider not in {"stripe", "globalpayments"}:
        raise ValueError(f"Unsupported PAYMENT_PROVIDER: {provider}")

    return Settings(
        payment_provider=provider,
        database_url=os.getenv("DATABASE_URL", ""),
        supabase_url=os.getenv("SUPABASE_URL", ""),
        supabase_service_role_key=os.getenv("SUPABASE_SERVICE_ROLE_KEY", ""),
        step_up_2fa_threshold_eur_minor=int(os.getenv("GP_STEP_UP_2FA_THRESHOLD_EUR_MINOR", "50000")),
        globalpayments=gp_config,
        stripe=stripe_config,
        supabase_jwt_secret=os.getenv("SUPABASE_JWT_SECRET", ""),
        supabase_jwt_audience=os.getenv("SUPABASE_JWT_AUDIENCE", "authenticated"),
    )
