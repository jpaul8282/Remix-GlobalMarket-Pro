from __future__ import annotations

import hashlib
import hmac
import json
import time
import unittest
import uuid
from datetime import datetime, timedelta, timezone

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.core.security import InMemoryRateLimiter
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import compute_hpp_response_signature
from app.providers.stripe.provider import StripeProvider
from app.providers.stripe.signature import compute_stripe_return_signature
from app.services.compliance_service import ComplianceMonitoringService
from app.services.ledger_service import LedgerService
from app.services.reconciliation_service import ReconciliationService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import TopupCheckoutService
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.compliance_repository import SqliteComplianceRepository
from app.storage.fx_repository import SqliteFxRepository
from app.storage.repository import SqliteBankingRepository


class _MockStripeGateway:
    def __init__(self, status_response: str = "succeeded") -> None:
        self.status_response = status_response

    def create_checkout_session(self, **kwargs):  # type: ignore[no-untyped-def]
        oid = kwargs["order_id"]
        return {
            "id": f"cs_test_{oid}",
            "url": f"https://checkout.stripe.com/c/pay/cs_test_{oid}",
            "client_secret": f"secret_{oid}",
        }

    def retrieve_transaction_status(self, **kwargs):  # type: ignore[no-untyped-def]
        oid = kwargs.get("order_id", "")
        return {
            "id": kwargs.get("gateway_transaction_id") or f"pi_recon_{oid}",
            "status": self.status_response,
        }

    def create_refund(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": f"re_test_{uuid.uuid4().hex[:8]}", "status": "succeeded"}

    def charge_payment_intent(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "pi_mit_1", "status": "succeeded"}


class _MockGpGateway:
    def query_transaction_status(self, **kwargs):  # type: ignore[no-untyped-def]
        tx_id = kwargs.get("gateway_transaction_id") or f"pasref_recon_{kwargs['order_id']}"
        return {
            "id": tx_id,
            "gateway_transaction_id": tx_id,
            "status": "CAPTURED",
        }

    def submit_refund(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": f"gp_rf_{uuid.uuid4().hex[:8]}", "status": "SUCCESS"}

    def charge_stored_token(self, **kwargs):  # type: ignore[no-untyped-def]
        return {"id": "gp_mit_1", "status": "CAPTURED"}


class Phase3GlobalMarketFlowsTests(unittest.TestCase):
    def setUp(self) -> None:
        self.decimals = {"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3}
        self.rules = {
            "EUR": CurrencyMethodRule(100, 5_000_000, ("card", "ideal"), ("card",)),
            "USD": CurrencyMethodRule(100, 5_000_000, ("card",), ("card",)),
        }
        self.stripe_webhook_secret = "whsec_phase3_test_secret"
        self.gp_shared_secret = "gp_phase3_shared_secret"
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
                shared_secret=self.gp_shared_secret,
                response_url="https://api.sandbox.example.com/payments/globalpayments/response",
                status_url="https://api.sandbox.example.com/webhooks/globalpayments",
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            stripe=StripeConfig(
                secret_key="sk_test_phase3_sandbox",
                webhook_secret=self.stripe_webhook_secret,
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            supabase_jwt_secret="phase3_supabase_jwt_secret_32_chars",
        )
        self.repo = SqliteBankingRepository(":memory:")
        self.fx_repo = SqliteFxRepository(self.repo.conn)
        self.compliance_repo = SqliteComplianceRepository(self.repo.conn)
        self.compliance_service = ComplianceMonitoringService(
            compliance_repository=self.compliance_repo,
            banking_repository=self.repo,
            settings=self.settings,
        )
        self.ledger = LedgerService(
            banking_repository=self.repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
            rate_limiter=InMemoryRateLimiter(max_requests=500, window_seconds=60),
            compliance_service=self.compliance_service,
        )
        self.user_id = str(uuid.uuid4())
        self.acct_id = str(uuid.uuid4())
        self.repo.seed_account(
            account_id=self.acct_id,
            user_id=self.user_id,
            currency="EUR",
            balance_minor=0,
            iban="NL91ABNA0417164300",
        )

    def _sign_stripe_webhook(self, payload: dict[str, object], ts: int) -> tuple[bytes, dict[str, str]]:
        raw = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        signed = f"{ts}.{raw.decode('utf-8')}".encode("utf-8")
        sig = hmac.new(self.stripe_webhook_secret.encode("utf-8"), signed, hashlib.sha256).hexdigest()
        return raw, {"Stripe-Signature": f"t={ts},v1={sig}"}

    def test_topup_return_never_credits_and_webhook_settles_with_compliance_flag(self) -> None:
        stripe_provider = StripeProvider(
            self.settings.stripe,
            gateway_client=_MockStripeGateway(),
        )
        topup_svc = TopupCheckoutService(
            provider=stripe_provider,
            repository=self.repo,
            settings=self.settings,
            rate_limiter=InMemoryRateLimiter(max_requests=500, window_seconds=60),
        )
        webhook_svc = GlobalPaymentsWebhookService(
            provider=stripe_provider,
            repository=self.repo,
            config=self.settings.globalpayments,
            compliance_service=self.compliance_service,
        )

        # > EUR 5,000 (500_001 minor) top-up requires step-up 2FA
        checkout = topup_svc.initiate_checkout(
            user_id=self.user_id,
            amount_minor=500_001,
            currency="EUR",
            method="card",
            idempotency_key="topup-large-1",
            step_up_verified=True,
        )
        self.assertEqual(checkout.status, "pending")

        # Customer return URL only reports UI state and NEVER credits the account
        ts = int(time.time())
        session_id = f"cs_test_{checkout.order_id}"
        ret_sig = compute_stripe_return_signature(
            order_id=checkout.order_id,
            session_id=session_id,
            timestamp=ts,
            webhook_secret=self.stripe_webhook_secret,
        )
        ret = webhook_svc.process_customer_return(
            payload={
                "order_id": checkout.order_id,
                "session_id": session_id,
                "timestamp": str(ts),
                "signature": ret_sig,
            }
        )
        self.assertEqual(ret.ui_state, "processing")
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 0)

        # Verified webhook settles payment and flags large_amount in compliance table
        event_payload = {
            "id": "evt_phase3_large_1",
            "type": "checkout.session.completed",
            "data": {
                "object": {
                    "id": f"cs_test_{checkout.order_id}",
                    "payment_intent": "pi_phase3_large_1",
                    "payment_status": "paid",
                    "currency": "eur",
                    "amount_total": 500_001,
                    "metadata": {"order_id": checkout.order_id},
                }
            },
        }
        raw_body, headers = self._sign_stripe_webhook(event_payload, ts)
        outcome = webhook_svc.process_status_update(
            payload=event_payload,
            headers=headers,
            raw_body=raw_body,
        )
        self.assertEqual(outcome.status, "settled")
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 500_001)

        flags = self.compliance_service.list_flagged_transactions()
        self.assertEqual(len(flags), 1)
        self.assertEqual(flags[0].rule, "large_amount")
        self.assertEqual(flags[0].amount_minor, 500_001)
        self.assertIsNotNone(flags[0].payment_id)

        # Duplicate webhook replay is ignored cleanly without double-crediting or duplicate flags
        dup = webhook_svc.process_status_update(
            payload=event_payload,
            headers=headers,
            raw_body=raw_body,
        )
        self.assertEqual(dup.status, "duplicate_ignored")
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 500_001)
        self.assertEqual(len(self.compliance_service.list_flagged_transactions()), 1)

    def test_compliance_flag_triage_resolution_and_validation(self) -> None:
        stripe_provider = StripeProvider(self.settings.stripe, gateway_client=_MockStripeGateway())
        topup_svc = TopupCheckoutService(
            provider=stripe_provider,
            repository=self.repo,
            settings=self.settings,
        )
        webhook_svc = GlobalPaymentsWebhookService(
            provider=stripe_provider,
            repository=self.repo,
            config=self.settings.globalpayments,
            compliance_service=self.compliance_service,
        )
        checkout = topup_svc.initiate_checkout(
            user_id=self.user_id,
            amount_minor=600_000,
            currency="EUR",
            method="card",
            idempotency_key="topup-triage-1",
            step_up_verified=True,
        )
        ts = int(time.time())
        event_payload = {
            "id": "evt_phase3_triage_1",
            "type": "payment_intent.succeeded",
            "data": {
                "object": {
                    "id": "pi_phase3_triage_1",
                    "currency": "eur",
                    "amount_received": 600_000,
                    "metadata": {"order_id": checkout.order_id},
                }
            },
        }
        raw_body, headers = self._sign_stripe_webhook(event_payload, ts)
        webhook_svc.process_status_update(payload=event_payload, headers=headers, raw_body=raw_body)

        open_flags = self.compliance_service.list_flagged_transactions(status="open")
        self.assertEqual(len(open_flags), 1)
        flag_id = open_flags[0].id

        with self.assertRaises(ValueError):
            self.compliance_service.resolve_flagged_transaction(
                flag_id=flag_id, status="invalid_state", actor_id="admin-1"
            )
        with self.assertRaises(KeyError):
            self.compliance_service.resolve_flagged_transaction(
                flag_id=str(uuid.uuid4()), status="cleared", actor_id="admin-1"
            )

        resolved = self.compliance_service.resolve_flagged_transaction(
            flag_id=flag_id,
            status="cleared",
            actor_id="admin-compliance-1",
            resolution_note="Verified SEPA source of funds",
        )
        self.assertEqual(resolved.status, "cleared")
        self.assertEqual(resolved.reviewed_by, "admin-compliance-1")
        self.assertIsNotNone(resolved.reviewed_at)
        self.assertEqual(resolved.resolution_note, "Verified SEPA source of funds")
        self.assertEqual(self.compliance_service.list_flagged_transactions(status="open"), [])
        self.assertEqual(len(self.compliance_service.list_flagged_transactions(status="cleared")), 1)

    def test_refunds_disputes_and_reconciliation_preserve_double_entry_invariants(self) -> None:
        gp_provider = GlobalPaymentsProvider(
            self.settings.globalpayments,
            gateway_client=_MockGpGateway(),
        )
        topup_svc = TopupCheckoutService(
            provider=gp_provider,
            repository=self.repo,
            settings=self.settings,
        )
        webhook_svc = GlobalPaymentsWebhookService(
            provider=gp_provider,
            repository=self.repo,
            config=self.settings.globalpayments,
            compliance_service=self.compliance_service,
        )
        refund_svc = RefundAndDisputeService(provider=gp_provider, repository=self.repo)
        recon_svc = ReconciliationService(provider=gp_provider, repository=self.repo, stale_after_minutes=15)

        # 1. Stale pending payment (> 15 min) reconciled via gateway status API
        checkout = topup_svc.initiate_checkout(
            user_id=self.user_id,
            amount_minor=20_000,
            currency="EUR",
            method="ideal",
            idempotency_key="gp-recon-1",
            step_up_verified=False,
        )
        stale_ts = (datetime.now(timezone.utc) - timedelta(minutes=25)).isoformat()
        self.repo.conn.execute(
            "UPDATE payments SET created_at = ? WHERE order_id = ?",
            (stale_ts, checkout.order_id),
        )
        self.repo.conn.commit()

        summary = recon_svc.reconcile_stale_payments()
        self.assertEqual(summary.settled, 1)
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 20_000)

        # 2. Partial refund + dispute freeze + resolution
        payment = self.repo.get_payment_by_order_id(checkout.order_id)
        assert payment is not None
        rf = refund_svc.refund_payment(
            payment_id=payment.id,
            amount_minor=5_000,
            reason="partial_return",
            idempotency_key="rf-key-1",
            actor_id="admin-ops-1",
        )
        self.assertEqual(rf.amount_minor, 5_000)
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 15_000)

        disp = refund_svc.open_manual_dispute(
            payment_id=payment.id,
            amount_minor=15_000,
            reason="buyer_chargeback",
            actor_id="admin-ops-1",
        )
        acct = self.repo.get_account(self.acct_id)
        self.assertEqual(acct.frozen_minor, 15_000)
        self.assertEqual(acct.balance_minor, 0)

        refund_svc.resolve_dispute(dispute_id=disp.id, outcome="won", actor_id="admin-ops-1")
        acct_after = self.repo.get_account(self.acct_id)
        self.assertEqual(acct_after.frozen_minor, 0)
        self.assertEqual(acct_after.balance_minor, 15_000)

        # 3. Also test GlobalPayments signed status webhook end-to-end
        gp_checkout = topup_svc.initiate_checkout(
            user_id=self.user_id,
            amount_minor=10_000,
            currency="EUR",
            method="card",
            idempotency_key="gp-webhook-1",
        )
        gp_ts = datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S")
        gp_payload = {
            "TIMESTAMP": gp_ts,
            "MERCHANT_ID": self.settings.globalpayments.merchant_id,
            "ORDER_ID": gp_checkout.order_id,
            "RESULT": "00",
            "MESSAGE": "Authorised",
            "PASREF": "pasref_gp_1",
            "AUTHCODE": "123456",
            "AMOUNT": "10000",
            "CURRENCY": "EUR",
        }
        gp_payload["SHA256HASH"] = compute_hpp_response_signature(
            timestamp=gp_ts,
            merchant_id=self.settings.globalpayments.merchant_id,
            order_id=gp_checkout.order_id,
            result="00",
            message="Authorised",
            pasref="pasref_gp_1",
            authcode="123456",
            shared_secret=self.gp_shared_secret,
            algorithm="sha256",
        )
        wh_out = webhook_svc.process_status_update(payload=gp_payload, headers={})
        self.assertEqual(wh_out.status, "settled")
        self.assertEqual(self.repo.get_account(self.acct_id).balance_minor, 25_000)

        # 4. Double-entry invariants hold across all credits, refunds, and settlements
        report = self.ledger.verify_double_entry_invariants()
        self.assertTrue(report.balanced)
        self.assertEqual(report.unbalanced_journals, [])
        self.assertEqual(report.negative_accounts, [])


if __name__ == "__main__":
    unittest.main()
