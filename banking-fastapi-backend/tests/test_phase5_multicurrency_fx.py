from __future__ import annotations

import unittest
from datetime import datetime, timedelta, timezone

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings
from app.core.security import InMemoryRateLimiter, StepUpRequiredError
from app.providers.base import ProviderValidationError
from app.services.fx_service import (
    FxConversionService,
    FxQuoteExpiredError,
    FxRateProvider,
    SilentConversionError,
)
from app.storage.fx_repository import SqliteFxRepository
from app.storage.repository import SqliteBankingRepository


class Phase5MultiCurrencyFxTests(unittest.TestCase):
    def setUp(self) -> None:
        self.now = datetime(2026, 12, 4, 7, 0, 0, tzinfo=timezone.utc)
        self.gp_config = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret_unit_test",
            minor_unit_decimals={"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3},
            currency_rules={
                "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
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
        self.banking_repo = SqliteBankingRepository(":memory:")
        self.fx_repo = SqliteFxRepository(self.banking_repo.conn)

        self.banking_repo.seed_account(account_id="acct-eur", user_id="user-1", currency="EUR", balance_minor=100_000)
        self.banking_repo.seed_account(account_id="acct-eur-2", user_id="user-2", currency="EUR", balance_minor=0)
        self.banking_repo.seed_account(account_id="acct-jpy", user_id="user-1", currency="JPY", balance_minor=0)
        self.banking_repo.seed_account(account_id="acct-kwd", user_id="user-1", currency="KWD", balance_minor=0)

        self.fx_service = FxConversionService(
            banking_repository=self.banking_repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
            rate_provider=FxRateProvider(default_margin_bps=50),
            rate_limiter=InMemoryRateLimiter(max_requests=50, window_seconds=60),
        )

    def test_zero_and_three_decimal_quotes_store_rate_margin_and_30s_expiry(self) -> None:
        # EUR 100.00 (10000 minor) -> JPY (0 decimals)
        q_jpy = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=10_000,
            now=self.now,
        )
        self.assertEqual(q_jpy.margin_bps, 50)
        self.assertEqual(q_jpy.expires_at, self.now + timedelta(seconds=30))
        self.assertGreater(q_jpy.target_amount_minor, 15_000)

        # EUR 100.00 (10000 minor) -> KWD (3 decimals)
        q_kwd = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="KWD",
            source_amount_minor=10_000,
            now=self.now,
        )
        self.assertEqual(q_kwd.source_amount_minor, 10_000)
        self.assertGreater(q_kwd.target_amount_minor, 30_000)  # ~33 KWD = 33000+ fils

    def test_no_silent_conversion_and_30s_expiry_and_consumed_guard(self) -> None:
        # Attempt cross-currency transfer without explicit quote -> blocked
        with self.assertRaises(SilentConversionError):
            self.fx_service.execute_transfer(
                user_id="user-1",
                source_account_id="acct-eur",
                target_account_id="acct-jpy",
                source_amount_minor=10_000,
                idempotency_key="fx-silent-1",
                fx_quote_id=None,
                now=self.now,
            )

        # Expired quote (31 seconds later) rejected
        expired_quote = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=10_000,
            now=self.now,
        )
        with self.assertRaises(FxQuoteExpiredError):
            self.fx_service.execute_transfer(
                user_id="user-1",
                source_account_id="acct-eur",
                target_account_id="acct-jpy",
                source_amount_minor=10_000,
                idempotency_key="fx-expired-1",
                fx_quote_id=expired_quote.id,
                now=self.now + timedelta(seconds=31),
            )
        self.assertEqual(self.fx_repo.get_quote(expired_quote.id).status, "expired")  # type: ignore[union-attr]

        # Valid quote within 29 seconds settles transfer atomically with rate, margin, expiry stored
        valid_quote = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="KWD",
            source_amount_minor=10_000,
            now=self.now,
        )
        tr = self.fx_service.execute_transfer(
            user_id="user-1",
            source_account_id="acct-eur",
            target_account_id="acct-kwd",
            source_amount_minor=10_000,
            idempotency_key="fx-valid-1",
            fx_quote_id=valid_quote.id,
            now=self.now + timedelta(seconds=29),
        )
        self.assertEqual(tr.fx_quote_id, valid_quote.id)
        self.assertEqual(tr.fx_rate, valid_quote.effective_rate)
        self.assertEqual(tr.fx_margin_bps, 50)
        self.assertEqual(tr.quote_expires_at, valid_quote.expires_at)
        self.assertEqual(tr.target_amount_minor, valid_quote.target_amount_minor)

        self.assertEqual(self.banking_repo.get_account("acct-eur").balance_minor, 90_000)  # type: ignore[union-attr]
        self.assertEqual(self.banking_repo.get_account("acct-kwd").balance_minor, valid_quote.target_amount_minor)  # type: ignore[union-attr]

        # Per-currency double-entry ledger balance check
        entries = self.banking_repo.list_ledger_entries()
        for ccy in ("EUR", "KWD"):
            debits = sum(e["amount_minor"] for e in entries if e["currency"] == ccy and e["direction"] == "DEBIT")
            credits = sum(e["amount_minor"] for e in entries if e["currency"] == ccy and e["direction"] == "CREDIT")
            self.assertEqual(debits, credits)

        # Idempotent replay returns same transfer; reusing consumed quote with new key fails
        replay = self.fx_service.execute_transfer(
            user_id="user-1",
            source_account_id="acct-eur",
            target_account_id="acct-kwd",
            source_amount_minor=10_000,
            idempotency_key="fx-valid-1",
            fx_quote_id=valid_quote.id,
            now=self.now + timedelta(seconds=29),
        )
        self.assertEqual(replay.id, tr.id)

        with self.assertRaises(ProviderValidationError):
            self.fx_service.execute_transfer(
                user_id="user-1",
                source_account_id="acct-eur",
                target_account_id="acct-kwd",
                source_amount_minor=10_000,
                idempotency_key="fx-reuse-consumed",
                fx_quote_id=valid_quote.id,
                now=self.now + timedelta(seconds=29),
            )

    def test_step_up_2fa_enforced_above_eur_500_on_fx_transfer(self) -> None:
        big_quote = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=60_000,  # EUR 600.00 > EUR 500 threshold
            now=self.now,
        )
        with self.assertRaises(StepUpRequiredError):
            self.fx_service.execute_transfer(
                user_id="user-1",
                source_account_id="acct-eur",
                target_account_id="acct-jpy",
                source_amount_minor=60_000,
                idempotency_key="fx-stepup-1",
                fx_quote_id=big_quote.id,
                step_up_verified=False,
                now=self.now,
            )

        settled = self.fx_service.execute_transfer(
            user_id="user-1",
            source_account_id="acct-eur",
            target_account_id="acct-jpy",
            source_amount_minor=60_000,
            idempotency_key="fx-stepup-1",
            fx_quote_id=big_quote.id,
            step_up_verified=True,
            now=self.now,
        )
        self.assertEqual(settled.status, "settled")


if __name__ == "__main__":
    unittest.main()
