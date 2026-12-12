from __future__ import annotations

import json
import unittest
from datetime import datetime, timedelta, timezone

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.core.redaction import REDACTED_MARKER
from app.providers.stripe.provider import StripeProvider
from app.services.fx_service import FxConversionService, FxQuoteExpiredError
from app.services.ledger_service import LedgerService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import TopupCheckoutService
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.fx_repository import SqliteFxRepository
from app.storage.repository import SqliteBankingRepository


class Phase5GlobalMarketFxAndOpsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.repo = SqliteBankingRepository(":memory:")
        self.fx_repo = SqliteFxRepository(self.repo.conn)
        decimals = {
            "EUR": 2,
            "USD": 2,
            "GBP": 2,
            "JPY": 0,
            "KWD": 3,
        }
        rules = {
            "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
            "JPY": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
            "KWD": CurrencyMethodRule(500, 1_000_000, ("card",), ("card",)),
        }
        self.gp_config = GlobalPaymentsConfig(
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret",
            response_url="https://api.example.com/payments/gp/response",
            status_url="https://api.example.com/webhooks/globalpayments",
            environment="sandbox",
            currency_rules=rules,
            minor_unit_decimals=decimals,
        )
        self.stripe_config = StripeConfig(
            secret_key="sk_test_phase5",
            webhook_secret="whsec_test_phase5",
            success_url="https://api.example.com/payments/stripe/response?status=success",
            cancel_url="https://api.example.com/payments/stripe/response?status=cancel",
            webhook_allowed_ips=("127.0.0.1", "::1"),
            currency_rules=rules,
            minor_unit_decimals=decimals,
        )
        self.settings = Settings(
            payment_provider="stripe",
            database_url="sqlite:///:memory:",
            supabase_url="",
            supabase_service_role_key="",
            step_up_2fa_threshold_eur_minor=50_000,
            supabase_jwt_secret="phase5-test-secret",
            globalpayments=self.gp_config,
            stripe=self.stripe_config,
        )
        self.provider = StripeProvider(self.settings.stripe)
        self.fx_service = FxConversionService(
            banking_repository=self.repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
        )
        self.ledger_service = LedgerService(
            banking_repository=self.repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
        )
        self.topup_service = TopupCheckoutService(
            provider=self.provider,
            repository=self.repo,
            settings=self.settings,
        )
        self.webhook_service = GlobalPaymentsWebhookService(
            provider=self.provider,
            repository=self.repo,
            config=self.gp_config,
            allowed_ips=("127.0.0.1", "::1"),
        )
        self.refund_service = RefundAndDisputeService(
            provider=self.provider,
            repository=self.repo,
        )

    def test_get_quote_for_user_owner_and_expiry(self) -> None:
        now = datetime(2026, 5, 1, 12, 0, 0, tzinfo=timezone.utc)
        self.repo.seed_account(
            account_id="acc-eur",
            user_id="user-1",
            currency="EUR",
            balance_minor=100_000,
            iban="NL91ABNA0417164300",
        )
        self.repo.seed_account(
            account_id="acc-jpy",
            user_id="user-1",
            currency="JPY",
            balance_minor=0,
        )

        quote = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=10_000,
            now=now,
        )
        fetched = self.fx_service.get_quote_for_user(
            user_id="user-1",
            quote_id=quote.id,
            now=now + timedelta(seconds=10),
        )
        self.assertEqual(fetched.status, "quoted")
        self.assertEqual(fetched.target_currency, "JPY")

        with self.assertRaises(PermissionError):
            self.fx_service.get_quote_for_user(
                user_id="user-2",
                quote_id=quote.id,
                now=now,
            )

        with self.assertRaises(KeyError):
            self.fx_service.get_quote_for_user(
                user_id="user-1",
                quote_id="missing-quote-id",
                now=now,
            )

        expired_view = self.fx_service.get_quote_for_user(
            user_id="user-1",
            quote_id=quote.id,
            now=now + timedelta(seconds=31),
        )
        self.assertEqual(expired_view.status, "expired")

        with self.assertRaises(FxQuoteExpiredError):
            self.fx_service.execute_transfer(
                user_id="user-1",
                source_account_id="acc-eur",
                target_account_id="acc-jpy",
                source_amount_minor=10_000,
                idempotency_key="expired-fx-1",
                fx_quote_id=quote.id,
                now=now + timedelta(seconds=31),
            )

    def test_multicurrency_fx_precision_and_ledger_balance(self) -> None:
        now = datetime(2026, 5, 1, 12, 0, 0, tzinfo=timezone.utc)
        self.repo.seed_account(
            account_id="acc-eur",
            user_id="user-1",
            currency="EUR",
            balance_minor=50_000,  # EUR 500.00 (2 decimals)
            iban="NL91ABNA0417164300",
        )
        self.repo.seed_account(
            account_id="acc-jpy",
            user_id="user-1",
            currency="JPY",
            balance_minor=0,  # 0 decimals
        )
        self.repo.seed_account(
            account_id="acc-kwd",
            user_id="user-1",
            currency="KWD",
            balance_minor=0,  # 3 decimals
        )

        q_jpy = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=10_000,  # EUR 100.00
            now=now,
        )
        tr_jpy = self.fx_service.execute_transfer(
            user_id="user-1",
            source_account_id="acc-eur",
            target_account_id="acc-jpy",
            source_amount_minor=10_000,
            idempotency_key="fx-eur-jpy-1",
            fx_quote_id=q_jpy.id,
            now=now + timedelta(seconds=5),
        )
        self.assertEqual(tr_jpy.target_amount_minor, q_jpy.target_amount_minor)
        self.assertGreater(tr_jpy.target_amount_minor, 15_000)  # > 15,000 JPY

        q_kwd = self.fx_service.create_quote(
            user_id="user-1",
            source_currency="EUR",
            target_currency="KWD",
            source_amount_minor=10_000,  # EUR 100.00
            now=now,
        )
        tr_kwd = self.fx_service.execute_transfer(
            user_id="user-1",
            source_account_id="acc-eur",
            target_account_id="acc-kwd",
            source_amount_minor=10_000,
            idempotency_key="fx-eur-kwd-1",
            fx_quote_id=q_kwd.id,
            now=now + timedelta(seconds=6),
        )
        self.assertEqual(tr_kwd.target_amount_minor, q_kwd.target_amount_minor)
        self.assertGreater(tr_kwd.target_amount_minor, 30_000)  # > 30.000 KWD in 3-decimal fils

        eur_acct = self.repo.get_account("acc-eur")
        jpy_acct = self.repo.get_account("acc-jpy")
        kwd_acct = self.repo.get_account("acc-kwd")
        assert eur_acct and jpy_acct and kwd_acct
        self.assertEqual(eur_acct.iban, "NL91ABNA0417164300")
        self.assertEqual(eur_acct.balance_minor, 30_000)
        self.assertEqual(jpy_acct.balance_minor, q_jpy.target_amount_minor)
        self.assertEqual(kwd_acct.balance_minor, q_kwd.target_amount_minor)

        report = self.ledger_service.verify_double_entry_invariants()
        self.assertTrue(report.balanced)
        self.assertEqual(report.unbalanced_journals, [])
        self.assertEqual(report.negative_accounts, [])

    def test_write_audit_log_auto_redacts_secrets_and_pii(self) -> None:
        self.repo.write_audit_log(
            actor_id="admin-1",
            action="security.inspection",
            entity_type="system",
            entity_id="ent-1",
            details_redacted={
                "authorization": "Bearer super-secret-jwt",
                "sha256hash": "deadbeef123456",
                "access_token": "tok_live_secret",
                "payer_email": "alice@example.com",
                "iban": "NL91ABNA0417164300",
                "last4": "42421234",
                "safe_note": "ok",
            },
        )
        rows = self.repo.list_audit_logs(limit=10)
        self.assertEqual(len(rows), 1)
        parsed = json.loads(rows[0]["details_redacted"])
        self.assertEqual(parsed["authorization"], REDACTED_MARKER)
        self.assertEqual(parsed["sha256hash"], REDACTED_MARKER)
        self.assertEqual(parsed["access_token"], REDACTED_MARKER)
        self.assertEqual(parsed["payer_email"], REDACTED_MARKER)
        self.assertEqual(parsed["iban"], REDACTED_MARKER)
        self.assertEqual(parsed["last4"], "***1234")
        self.assertEqual(parsed["safe_note"], "ok")

    def test_dead_letter_listing_and_retry_resolution(self) -> None:
        self.repo.seed_account(
            account_id="acc-dlq",
            user_id="user-dlq",
            currency="EUR",
            balance_minor=0,
        )
        checkout = self.topup_service.initiate_checkout(
            user_id="user-dlq",
            amount_minor=7_500,
            currency="EUR",
            method="card",
            idempotency_key="dlq-topup-1",
        )
        self.repo.enqueue_dead_letter(
            event_key="evt_dlq_1",
            channel="status_update",
            payload_redacted={
                "id": "evt_dlq_1",
                "type": "payment_intent.succeeded",
                "data": {
                    "object": {
                        "id": "pi_dlq_1",
                        "status": "succeeded",
                        "metadata": {"order_id": checkout.order_id},
                    }
                },
            },
            error_message="transient db timeout",
        )
        # Backdate next_retry_at so it is immediately due
        self.repo.conn.execute(
            "UPDATE gp_dead_letter_events SET next_retry_at = ?",
            ((datetime.now(timezone.utc) - timedelta(seconds=10)).isoformat(),),
        )
        self.repo.conn.commit()

        before = self.repo.list_dead_letters(limit=20)
        self.assertEqual(len(before), 1)
        self.assertEqual(before[0].status, "pending_retry")

        resolved = self.webhook_service.retry_due_dead_letters()
        self.assertEqual(resolved, 1)

        after = self.repo.list_dead_letters(limit=20)
        self.assertEqual(after[0].status, "resolved")
        acct = self.repo.get_account("acc-dlq")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 7_500)

    def test_full_lifecycle_double_entry_invariants(self) -> None:
        now = datetime(2026, 5, 1, 14, 0, 0, tzinfo=timezone.utc)
        self.repo.seed_account(account_id="u1-eur", user_id="u1", currency="EUR", balance_minor=0, iban="NL91ABNA0417164300")
        self.repo.seed_account(account_id="u1-jpy", user_id="u1", currency="JPY", balance_minor=0)
        self.repo.seed_account(account_id="u2-eur", user_id="u2", currency="EUR", balance_minor=0, iban="DE89370400440532013000")

        checkout = self.topup_service.initiate_checkout(
            user_id="u1",
            amount_minor=40_000,
            currency="EUR",
            method="card",
            idempotency_key="p5-full-topup",
        )
        self.repo.apply_verified_topup_result(
            order_id=checkout.order_id,
            gateway_transaction_id="pi_full_1",
            result_status="success",
            event_key="evt_full_1",
            raw_payload_redacted={"order_id": checkout.order_id},
        )
        payment = self.repo.get_payment_by_order_id(checkout.order_id)
        assert payment is not None

        quote = self.fx_service.create_quote(
            user_id="u1",
            source_currency="EUR",
            target_currency="JPY",
            source_amount_minor=10_000,
            now=now,
        )
        self.fx_service.execute_transfer(
            user_id="u1",
            source_account_id="u1-eur",
            target_account_id="u1-jpy",
            source_amount_minor=10_000,
            idempotency_key="p5-fx-1",
            fx_quote_id=quote.id,
            now=now,
        )
        self.fx_service.execute_transfer(
            user_id="u1",
            source_account_id="u1-eur",
            to_iban="DE89370400440532013000",
            source_amount_minor=5_000,
            currency="EUR",
            idempotency_key="p5-iban-1",
            now=now,
        )
        self.repo.apply_verified_refund(
            payment_id=payment.id,
            gateway_refund_id="re_full_1",
            amount_minor=5_000,
            currency="EUR",
            reason="partial_customer_refund",
            idempotency_key="p5-refund-1",
            actor_id="admin-1",
        )

        report = self.ledger_service.verify_double_entry_invariants()
        self.assertTrue(report.balanced)
        self.assertGreaterEqual(report.total_journals, 5)
        self.assertEqual(report.unbalanced_journals, [])
        self.assertEqual(report.negative_accounts, [])


if __name__ == "__main__":
    unittest.main()
