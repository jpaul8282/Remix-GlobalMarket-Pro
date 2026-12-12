from __future__ import annotations

import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.core.jwt_auth import JwtVerificationError, create_supabase_jwt, verify_supabase_jwt
from app.core.security import InMemoryRateLimiter
from app.providers.base import ProviderValidationError
from app.providers.factory import create_payment_provider
from app.providers.stripe.provider import StripeProvider
from app.services.ledger_service import LedgerService
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.storage.fx_repository import SqliteFxRepository
from app.storage.repository import SqliteBankingRepository


class _StubStripeClient:
    def create_checkout_session(self, **kwargs):  # type: ignore[no-untyped-def]
        oid = kwargs["order_id"]
        return {
            "id": f"cs_test_{oid}",
            "url": f"https://checkout.stripe.com/c/pay/cs_test_{oid}",
            "client_secret": f"secret_{oid}",
        }

    def retrieve_transaction_status(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": kwargs.get("gateway_transaction_id") or "pi_test_1", "status": "succeeded"}

    def create_refund(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "re_test_1", "status": "succeeded"}

    def charge_payment_intent(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "pi_test_mit_1", "status": "succeeded"}


class Phase1FoundationTransfersTests(unittest.TestCase):
    def setUp(self) -> None:
        self.jwt_secret = "phase1_test_supabase_jwt_secret_32_chars_min"
        self.decimals = {"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3}
        self.rules = {
            "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
            "USD": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
        }
        self.settings = Settings(
            payment_provider="stripe",
            database_url="",
            supabase_url="https://sandbox.supabase.co",
            supabase_service_role_key="sb_secret_sandbox",
            step_up_2fa_threshold_eur_minor=50_000,
            globalpayments=GlobalPaymentsConfig(
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            stripe=StripeConfig(
                secret_key="sk_test_phase1_sandbox",
                webhook_secret="whsec_test_phase1_sandbox",
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            supabase_jwt_secret=self.jwt_secret,
            supabase_jwt_audience="authenticated",
        )
        self.banking_repo = SqliteBankingRepository(":memory:")
        self.fx_repo = SqliteFxRepository(self.banking_repo.conn)
        self.ledger = LedgerService(
            banking_repository=self.banking_repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
            rate_limiter=InMemoryRateLimiter(max_requests=500, window_seconds=60),
        )

        self.acct_a = "11111111-1111-4111-8111-111111111111"
        self.acct_b = "22222222-2222-4222-8222-222222222222"
        self.banking_repo.seed_account(
            account_id=self.acct_a, user_id="user-a", currency="EUR", balance_minor=10_000
        )
        self.banking_repo.seed_account(
            account_id=self.acct_b, user_id="user-b", currency="EUR", balance_minor=5_000
        )

    def test_supabase_jwt_verification_claims_expiry_audience_and_tampering(self) -> None:
        now = int(time.time())
        token = create_supabase_jwt(
            user_id="user-a",
            jwt_secret=self.jwt_secret,
            email="user-a@example.com",
            aal="aal2",
            expires_in_seconds=300,
            now_epoch=now,
        )
        principal = verify_supabase_jwt(
            token,
            jwt_secret=self.jwt_secret,
            expected_audience="authenticated",
            now_epoch=now,
        )
        self.assertEqual(principal.user_id, "user-a")
        self.assertEqual(principal.email, "user-a@example.com")
        self.assertTrue(principal.is_step_up_aal2)

        with self.assertRaises(JwtVerificationError):
            verify_supabase_jwt(token, jwt_secret="wrong_secret", now_epoch=now)

        with self.assertRaises(JwtVerificationError):
            verify_supabase_jwt(token, jwt_secret=self.jwt_secret, now_epoch=now + 600)

        with self.assertRaises(JwtVerificationError):
            verify_supabase_jwt(
                token, jwt_secret=self.jwt_secret, expected_audience="admin_only", now_epoch=now
            )

    def test_stripe_test_mode_is_first_provider_via_factory(self) -> None:
        factory_provider = create_payment_provider(self.settings)
        self.assertEqual(factory_provider.name, "stripe")
        self.assertIsInstance(factory_provider, StripeProvider)

        stripe = StripeProvider(self.settings.stripe, gateway_client=_StubStripeClient())
        session = stripe.create_topup_checkout(
            order_id="ORD-PHASE1-STRIPE-1",
            amount_minor=2_500,
            currency="EUR",
            method="card",
        )
        self.assertEqual(session.provider, "stripe")
        self.assertIn("checkout.stripe.com", session.url)

    def test_double_entry_transfer_and_frozen_funds_and_missing_idempotency(self) -> None:
        with self.assertRaises(IdempotencyMissingError):
            self.ledger.transfer_same_currency(
                user_id="user-a",
                source_account_id=self.acct_a,
                target_account_id=self.acct_b,
                amount_minor=1_000,
                idempotency_key="",
            )

        # Freeze 80.00 EUR on account A (leaving 20.00 EUR available)
        self.banking_repo.conn.execute(
            "UPDATE accounts SET frozen_minor = 8000 WHERE id = ?", (self.acct_a,)
        )
        self.banking_repo.conn.commit()
        with self.assertRaises(ProviderValidationError):
            self.ledger.transfer_same_currency(
                user_id="user-a",
                source_account_id=self.acct_a,
                target_account_id=self.acct_b,
                amount_minor=2_500,
                idempotency_key="tr-frozen-fail",
            )

        tr = self.ledger.transfer_same_currency(
            user_id="user-a",
            source_account_id=self.acct_a,
            target_account_id=self.acct_b,
            amount_minor=2_000,
            idempotency_key="tr-available-ok",
        )
        self.assertEqual(tr.source_amount_minor, 2_000)
        self.assertEqual(self.banking_repo.get_account(self.acct_a).balance_minor, 8_000)  # type: ignore[union-attr]
        self.assertEqual(self.banking_repo.get_account(self.acct_b).balance_minor, 7_000)  # type: ignore[union-attr]
        report = self.ledger.verify_double_entry_invariants()
        self.assertTrue(report.balanced)
        self.assertEqual(report.total_journals, 1)

    def test_concurrent_transfers_prevent_overdraft_via_row_locking(self) -> None:
        """20 threads race to debit 10.00 EUR from a 100.00 EUR balance; strictly 10 succeed."""
        barrier = threading.Barrier(20)

        def worker(idx: int) -> str:
            barrier.wait(timeout=5)
            try:
                self.ledger.transfer_same_currency(
                    user_id="user-a",
                    source_account_id=self.acct_a,
                    target_account_id=self.acct_b,
                    amount_minor=1_000,
                    idempotency_key=f"race-{idx}",
                )
                return "ok"
            except ProviderValidationError:
                return "rejected"

        with ThreadPoolExecutor(max_workers=20) as pool:
            results = list(pool.map(worker, range(20)))

        self.assertEqual(results.count("ok"), 10)
        self.assertEqual(results.count("rejected"), 10)
        self.assertEqual(self.banking_repo.get_account(self.acct_a).balance_minor, 0)  # type: ignore[union-attr]
        self.assertEqual(self.banking_repo.get_account(self.acct_b).balance_minor, 15_000)  # type: ignore[union-attr]
        report = self.ledger.verify_double_entry_invariants()
        self.assertTrue(report.balanced)
        self.assertEqual(report.negative_accounts, [])
        self.assertEqual(report.total_journals, 10)

    def test_concurrent_bidirectional_transfers_no_deadlock(self) -> None:
        """Concurrent A->B and B->A transfers complete without deadlocks and conserve total funds."""
        barrier = threading.Barrier(12)

        def run_op(idx: int) -> str:
            barrier.wait(timeout=5)
            if idx % 2 == 0:
                tr = self.ledger.transfer_same_currency(
                    user_id="user-a",
                    source_account_id=self.acct_a,
                    target_account_id=self.acct_b,
                    amount_minor=500,
                    idempotency_key=f"ab-{idx}",
                )
            else:
                tr = self.ledger.transfer_same_currency(
                    user_id="user-b",
                    source_account_id=self.acct_b,
                    target_account_id=self.acct_a,
                    amount_minor=250,
                    idempotency_key=f"ba-{idx}",
                )
            return tr.id

        with ThreadPoolExecutor(max_workers=12) as pool:
            ids = list(pool.map(run_op, range(12)))

        self.assertEqual(len(set(ids)), 12)
        bal_a = self.banking_repo.get_account(self.acct_a).balance_minor  # type: ignore[union-attr]
        bal_b = self.banking_repo.get_account(self.acct_b).balance_minor  # type: ignore[union-attr]
        # 6 * 500 = 3000 sent A->B; 6 * 250 = 1500 sent B->A => A=8500, B=6500
        self.assertEqual(bal_a, 8_500)
        self.assertEqual(bal_b, 6_500)
        self.assertEqual(bal_a + bal_b, 15_000)
        self.assertTrue(self.ledger.verify_double_entry_invariants().balanced)

    def test_concurrent_idempotent_retries_and_parameter_conflict(self) -> None:
        """10 parallel retries with identical Idempotency-Key create only 1 ledger journal."""
        barrier = threading.Barrier(10)

        def retry_worker(_: int) -> str:
            barrier.wait(timeout=5)
            tr = self.ledger.transfer_same_currency(
                user_id="user-a",
                source_account_id=self.acct_a,
                target_account_id=self.acct_b,
                amount_minor=1_500,
                idempotency_key="same-idem-key-001",
            )
            return tr.id

        with ThreadPoolExecutor(max_workers=10) as pool:
            transfer_ids = list(pool.map(retry_worker, range(10)))

        self.assertEqual(len(set(transfer_ids)), 1)
        self.assertEqual(self.banking_repo.get_account(self.acct_a).balance_minor, 8_500)  # type: ignore[union-attr]
        self.assertEqual(self.banking_repo.get_account(self.acct_b).balance_minor, 6_500)  # type: ignore[union-attr]
        self.assertEqual(self.ledger.verify_double_entry_invariants().total_journals, 1)

        with self.assertRaises(IdempotencyConflictError):
            self.ledger.transfer_same_currency(
                user_id="user-a",
                source_account_id=self.acct_a,
                target_account_id=self.acct_b,
                amount_minor=2_500,
                idempotency_key="same-idem-key-001",
            )


if __name__ == "__main__":
    unittest.main()
