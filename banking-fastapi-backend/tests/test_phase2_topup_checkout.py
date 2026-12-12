from __future__ import annotations

import unittest
from datetime import datetime, timezone

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings
from app.core.redaction import REDACTED_MARKER
from app.core.security import InMemoryRateLimiter, RateLimitExceededError, StepUpRequiredError
from app.providers.base import ProviderValidationError
from app.providers.globalpayments.mapping import HPP_FIELDS
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import compute_hpp_request_signature
from app.services.topup_service import (
    IdempotencyConflictError,
    IdempotencyMissingError,
    TopupCheckoutService,
)
from app.storage.repository import SqliteBankingRepository


class Phase2TopupCheckoutTests(unittest.TestCase):
    def setUp(self) -> None:
        self.now = datetime(2026, 12, 3, 20, 0, 0, tzinfo=timezone.utc)
        self.gp_config = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret_unit_test",
            app_id="sandbox_app_id",
            app_key="sandbox_app_key_unit_test",
            response_url="https://app.sandbox.example.com/topups/processing",
            status_url="https://api.sandbox.example.com/webhooks/globalpayments",
            base_url="https://pay.sandbox.realexpayments.com/pay",
            signature_algorithm="sha256",
            minor_unit_decimals={"EUR": 2, "USD": 2, "JPY": 0, "KWD": 3},
            currency_rules={
                "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
                "USD": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
                "JPY": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
                "KWD": CurrencyMethodRule(500, 1_000_000, ("card",), ("card",)),
            },
        )
        self.settings = Settings(
            payment_provider="globalpayments",
            database_url="",
            supabase_url="",
            supabase_service_role_key="",
            step_up_2fa_threshold_eur_minor=50_000,
            globalpayments=self.gp_config,
        )
        self.repo = SqliteBankingRepository(":memory:")
        self.repo.seed_account(account_id="acct-eur", user_id="user-1", currency="EUR", balance_minor=0)
        self.repo.seed_account(account_id="acct-usd", user_id="user-1", currency="USD", balance_minor=0)
        self.repo.seed_account(account_id="acct-jpy", user_id="user-1", currency="JPY", balance_minor=0)
        self.repo.seed_account(account_id="acct-kwd", user_id="user-1", currency="KWD", balance_minor=0)
        self.provider = GlobalPaymentsProvider(self.gp_config, clock=lambda: self.now)
        self.service = TopupCheckoutService(
            provider=self.provider,
            repository=self.repo,
            settings=self.settings,
            rate_limiter=InMemoryRateLimiter(max_requests=5, window_seconds=60),
        )

    def test_hpp_topup_creates_pending_payment_and_signed_form_fields(self) -> None:
        res = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=15_000,
            currency="EUR",
            method="ideal",
            idempotency_key="idem-eur-1",
            save_payment_method=True,
            client_ip="127.0.0.1",
        )
        self.assertEqual(res.status, "pending")
        self.assertEqual(res.url, "https://pay.sandbox.realexpayments.com/pay")
        self.assertEqual(res.integration_style, "hpp")

        fields = res.form_fields
        self.assertEqual(fields[HPP_FIELDS.merchant_id], "sandbox_merchant_id")
        self.assertEqual(fields[HPP_FIELDS.account], "internet")
        self.assertEqual(fields[HPP_FIELDS.amount], "15000")
        self.assertEqual(fields[HPP_FIELDS.currency], "EUR")
        self.assertEqual(fields[HPP_FIELDS.pm_methods], "ideal")
        self.assertEqual(fields[HPP_FIELDS.response_url], self.gp_config.response_url)
        self.assertEqual(fields[HPP_FIELDS.status_url], self.gp_config.status_url)
        self.assertEqual(fields[HPP_FIELDS.card_storage_enable], "1")
        self.assertEqual(fields[HPP_FIELDS.stored_credential_initiator], "cardholder")

        expected_sig = compute_hpp_request_signature(
            timestamp=fields[HPP_FIELDS.timestamp],
            merchant_id="sandbox_merchant_id",
            order_id=res.order_id,
            amount="15000",
            currency="EUR",
            shared_secret=self.gp_config.shared_secret,
            algorithm="sha256",
        )
        self.assertEqual(fields[HPP_FIELDS.signature_sha256], expected_sig)

        stored = self.repo.get_payment_by_order_id(res.order_id)
        self.assertIsNotNone(stored)
        assert stored is not None
        self.assertEqual(stored.status, "pending")
        self.assertEqual(stored.amount_minor, 15_000)

        # Audit log must redact the HPP signature hash
        audits = self.repo.list_audit_logs()
        self.assertEqual(len(audits), 1)
        self.assertIn(REDACTED_MARKER, audits[0]["details_redacted"])
        self.assertNotIn(expected_sig, audits[0]["details_redacted"])

    def test_idempotency_returns_same_response_and_rejects_mismatched_payload(self) -> None:
        with self.assertRaises(IdempotencyMissingError):
            self.service.initiate_checkout(
                user_id="user-1",
                amount_minor=2_000,
                currency="EUR",
                method="card",
                idempotency_key="",
            )

        first = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=2_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-replay-1",
        )
        second = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=2_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-replay-1",
        )
        self.assertEqual(first.order_id, second.order_id)
        self.assertEqual(first.form_fields, second.form_fields)

        with self.assertRaises(IdempotencyConflictError):
            self.service.initiate_checkout(
                user_id="user-1",
                amount_minor=3_000,
                currency="EUR",
                method="card",
                idempotency_key="idem-replay-1",
            )

    def test_currency_method_limits_and_zero_three_decimal_formatting(self) -> None:
        # iDEAL disabled for USD
        with self.assertRaises(ProviderValidationError):
            self.service.initiate_checkout(
                user_id="user-1",
                amount_minor=2_500,
                currency="USD",
                method="ideal",
                idempotency_key="idem-usd-bad",
            )

        # Zero-decimal JPY
        jpy = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=1500,
            currency="JPY",
            method="card",
            idempotency_key="idem-jpy-1",
        )
        self.assertEqual(jpy.form_fields[HPP_FIELDS.amount], "1500")
        self.assertEqual(jpy.form_fields[HPP_FIELDS.currency], "JPY")

        # Three-decimal KWD
        kwd = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=2500,
            currency="KWD",
            method="card",
            idempotency_key="idem-kwd-1",
        )
        self.assertEqual(kwd.form_fields[HPP_FIELDS.amount], "2500")
        self.assertEqual(kwd.form_fields[HPP_FIELDS.currency], "KWD")

    def test_hosted_fields_integration_flag_and_step_up_and_rate_limit(self) -> None:
        # > EUR 500 requires step-up 2FA
        with self.assertRaises(StepUpRequiredError):
            self.service.initiate_checkout(
                user_id="user-1",
                amount_minor=50_001,
                currency="EUR",
                method="card",
                idempotency_key="idem-stepup-1",
                step_up_verified=False,
            )

        ok = self.service.initiate_checkout(
            user_id="user-1",
            amount_minor=50_001,
            currency="EUR",
            method="card",
            idempotency_key="idem-stepup-2",
            step_up_verified=True,
        )
        self.assertEqual(ok.status, "pending")

        # Hosted-fields style flag
        hf_config = GlobalPaymentsConfig(
            **{**self.gp_config.__dict__, "integration_style": "hosted_fields"}
        )
        hf_provider = GlobalPaymentsProvider(hf_config, clock=lambda: self.now)
        hf_service = TopupCheckoutService(
            provider=hf_provider,
            repository=self.repo,
            settings=self.settings,
        )
        hf_res = hf_service.initiate_checkout(
            user_id="user-1",
            amount_minor=4_000,
            currency="USD",
            method="card",
            idempotency_key="idem-hf-1",
        )
        self.assertEqual(hf_res.integration_style, "hosted_fields")
        self.assertIsNotNone(hf_res.client_token)

        # Rate limiter blocks on > max_requests
        self.repo.seed_account(account_id="acct-rl", user_id="user-rl", currency="EUR", balance_minor=0)
        rl_service = TopupCheckoutService(
            provider=self.provider,
            repository=self.repo,
            settings=self.settings,
            rate_limiter=InMemoryRateLimiter(max_requests=3, window_seconds=60),
        )
        for idx in range(3):
            rl_service.initiate_checkout(
                user_id="user-rl",
                amount_minor=1_000,
                currency="EUR",
                method="card",
                idempotency_key=f"idem-rl-{idx}",
            )
        with self.assertRaises(RateLimitExceededError):
            rl_service.initiate_checkout(
                user_id="user-rl",
                amount_minor=1_000,
                currency="EUR",
                method="card",
                idempotency_key="idem-rl-overflow",
            )


if __name__ == "__main__":
    unittest.main()
