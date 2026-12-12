from __future__ import annotations

import hashlib
import hmac
import json
import os
import time
import unittest
import uuid
from datetime import datetime, timezone
from unittest.mock import patch

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.providers.base import ProviderValidationError
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.stripe.provider import StripeProvider
from app.services.billing_service import BillingEngineService
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.billing_repository import SqliteBillingRepository
from app.storage.repository import SqliteBankingRepository
from app.workers.billing_worker import build_default_billing_service, run_daily_billing_sync


class _MockStripeCheckoutGateway:
    def create_checkout_session(self, **kwargs):  # type: ignore[no-untyped-def]
        oid = kwargs["order_id"]
        return {
            "id": f"cs_test_{oid}",
            "url": f"https://checkout.stripe.com/c/pay/cs_test_{oid}",
            "client_secret": f"secret_{oid}",
        }

    def retrieve_transaction_status(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "pi_test_1", "status": "succeeded"}

    def create_refund(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "re_test_1", "status": "succeeded"}

    def charge_payment_intent(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "pi_mit_1", "status": "succeeded"}


class Phase4GlobalMarketBillingFlowsTests(unittest.TestCase):
    def setUp(self) -> None:
        self.decimals = {"EUR": 2, "USD": 2, "GBP": 2}
        self.rules = {
            "EUR": CurrencyMethodRule(100, 5_000_000, ("card", "ideal"), ("card",)),
            "USD": CurrencyMethodRule(100, 5_000_000, ("card",), ("card",)),
        }
        self.stripe_webhook_secret = "whsec_phase4_test_secret"
        self.settings = Settings(
            payment_provider="stripe",
            database_url="",
            supabase_url="https://sandbox.supabase.co",
            supabase_service_role_key="sb_secret_sandbox",
            step_up_2fa_threshold_eur_minor=50_000,
            globalpayments=GlobalPaymentsConfig(
                environment="sandbox",
                integration_style="hpp",
                merchant_id="sandbox_merchant",
                account="internet",
                shared_secret="gp_phase4_secret",
                response_url="https://api.sandbox.example.com/payments/globalpayments/response",
                status_url="https://api.sandbox.example.com/webhooks/globalpayments",
                ideal_recurring_enabled=False,
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            stripe=StripeConfig(
                secret_key="sk_test_phase4_sandbox",
                webhook_secret=self.stripe_webhook_secret,
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            supabase_jwt_secret="phase4_supabase_jwt_secret_32_chars",
        )
        self.repo = SqliteBankingRepository(":memory:")
        self.billing_repo = SqliteBillingRepository(self.repo.conn)
        self.stripe_provider = StripeProvider(
            self.settings.stripe,
            gateway_client=_MockStripeCheckoutGateway(),
        )
        self.billing_svc = BillingEngineService(
            provider=self.stripe_provider,
            banking_repository=self.repo,
            billing_repository=self.billing_repo,
            settings=self.settings,
        )
        self.webhook_svc = GlobalPaymentsWebhookService(
            provider=self.stripe_provider,
            repository=self.repo,
            config=self.settings.globalpayments,
            billing_repository=self.billing_repo,
        )

        self.free_plan = self.billing_repo.upsert_plan(code="free", name="Free Tier", interval="free")
        self.pro_plan = self.billing_repo.upsert_plan(code="pro_monthly", name="Pro Monthly", interval="monthly")
        self.billing_repo.upsert_plan_price(
            plan_id=self.pro_plan.id, currency="EUR", amount_minor=2_000, vat_bps=2100
        )

        self.user_id = str(uuid.uuid4())
        self.other_user_id = str(uuid.uuid4())
        self.acct_id = str(uuid.uuid4())
        self.repo.seed_account(
            account_id=self.acct_id, user_id=self.user_id, currency="EUR", balance_minor=0
        )

    def _sign_stripe(self, payload: dict[str, object]) -> tuple[bytes, dict[str, str]]:
        ts = int(time.time())
        raw = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        sig = hmac.new(
            self.stripe_webhook_secret.encode("utf-8"),
            f"{ts}.{raw.decode('utf-8')}".encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()
        return raw, {"Stripe-Signature": f"t={ts},v1={sig}"}

    def test_subscription_checkout_consent_and_webhook_activation_with_stripe(self) -> None:
        plans = self.billing_svc.list_plans()
        self.assertTrue(any(p["code"] == "pro_monthly" and p["prices"][0]["amount_minor"] == 2_000 for p in plans))

        with self.assertRaises(ProviderValidationError):
            self.billing_svc.start_subscription_checkout(
                user_id=self.user_id,
                plan_code="pro_monthly",
                currency="EUR",
                method="card",
                consent_given=False,
            )

        with self.assertRaises(ProviderValidationError):
            self.billing_svc.start_subscription_checkout(
                user_id=self.user_id,
                plan_code="pro_monthly",
                currency="EUR",
                method="ideal",
                consent_given=True,
            )

        checkout = self.billing_svc.start_subscription_checkout(
            user_id=self.user_id,
            plan_code="pro_monthly",
            currency="EUR",
            method="card",
            consent_given=True,
        )
        inv = self.billing_repo.get_invoice(checkout["invoice_id"])
        assert inv is not None
        self.assertEqual(inv.subtotal_minor, 2_000)
        self.assertEqual(inv.vat_minor, 420)
        self.assertEqual(inv.total_minor, 2_420)

        payload = {
            "id": "evt_sub_cit_1",
            "type": "checkout.session.completed",
            "data": {
                "object": {
                    "id": f"cs_test_{checkout['order_id']}",
                    "payment_intent": "pi_sub_cit_1",
                    "payment_status": "paid",
                    "currency": "eur",
                    "amount_total": 2_420,
                    "customer": f"cus_{self.user_id[:8]}",
                    "payment_method": "pm_card_visa_4242",
                    "setup_future_usage": "off_session",
                    "payment_method_details": {
                        "card": {"brand": "visa", "last4": "4242", "exp_month": 12, "exp_year": 2030}
                    },
                    "metadata": {"order_id": checkout["order_id"], "save_payment_method": "true"},
                }
            },
        }
        raw_body, headers = self._sign_stripe(payload)
        outcome = self.webhook_svc.process_status_update(
            payload=payload,
            headers=headers,
            raw_body=raw_body,
        )
        self.assertEqual(outcome.status, "settled")

        sub = self.billing_repo.get_subscription(checkout["subscription_id"])
        assert sub is not None
        self.assertEqual(sub.status, "active")
        self.assertIsNotNone(sub.payment_method_id)

        paid_inv = self.billing_repo.get_invoice(checkout["invoice_id"])
        assert paid_inv is not None
        self.assertEqual(paid_inv.status, "paid")

        _, pdf_bytes = self.billing_svc.get_invoice_pdf_bytes(
            user_id=self.user_id,
            invoice_id=paid_inv.id,
            customer_email="billing-user@example.com",
        )
        self.assertTrue(pdf_bytes.startswith(b"%PDF-1.4"))
        self.assertIn(b"billing-user@example.com", pdf_bytes)
        self.assertIn(b"VAT \\(21.00%\\)", pdf_bytes)
        self.assertIn(b"EUR 24.20", pdf_bytes)

    def test_payment_method_revocation_and_ownership_enforcement(self) -> None:
        pm = self.billing_repo.save_payment_method(
            user_id=self.user_id,
            provider="stripe",
            token="pm_revoke_1",
            payer_ref="cus_1",
            method="card",
            brand="MASTERCARD",
            last4="5555",
            exp_mmyy="1029",
            consent_given=True,
        )
        now = datetime.now(timezone.utc)
        sub = self.billing_repo.create_subscription(
            user_id=self.user_id,
            plan_id=self.pro_plan.id,
            payment_method_id=pm.id,
            currency="EUR",
            current_period_start=now,
            current_period_end=now,
        )
        self.assertEqual(sub.payment_method_id, pm.id)

        with self.assertRaises(ProviderValidationError):
            self.billing_svc.revoke_payment_method(user_id=self.other_user_id, payment_method_id=pm.id)

        revoked = self.billing_svc.revoke_payment_method(user_id=self.user_id, payment_method_id=pm.id)
        self.assertEqual(revoked.status, "revoked")
        self.assertFalse(revoked.is_default)
        self.assertEqual(self.billing_repo.list_payment_methods(self.user_id), [])

        updated_sub = self.billing_repo.get_subscription(sub.id)
        assert updated_sub is not None
        self.assertIsNone(updated_sub.payment_method_id)

    def test_billing_worker_uses_configured_payment_provider(self) -> None:
        with patch.dict(
            os.environ,
            {
                "PAYMENT_PROVIDER": "stripe",
                "STRIPE_SECRET_KEY": "sk_test_worker_sandbox",
                "STRIPE_WEBHOOK_SECRET": "whsec_worker_sandbox",
                "DATABASE_URL": "",
            },
        ):
            svc_stripe = build_default_billing_service()
            self.assertIsInstance(svc_stripe.provider, StripeProvider)
            summary = run_daily_billing_sync(svc_stripe)
            self.assertEqual(summary.due_checked, 0)

        with patch.dict(
            os.environ,
            {
                "PAYMENT_PROVIDER": "globalpayments",
                "GP_MERCHANT_ID": "sandbox_merch",
                "GP_SHARED_SECRET": "sandbox_secret",
                "DATABASE_URL": "",
            },
        ):
            svc_gp = build_default_billing_service()
            self.assertIsInstance(svc_gp.provider, GlobalPaymentsProvider)


if __name__ == "__main__":
    unittest.main()
