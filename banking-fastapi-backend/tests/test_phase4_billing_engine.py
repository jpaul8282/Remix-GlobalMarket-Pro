from __future__ import annotations

import json
import threading
import unittest
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings
from app.providers.base import ProviderValidationError
from app.providers.globalpayments.mapping import HPP_FIELDS
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import compute_hpp_response_signature, format_gp_timestamp
from app.services.billing_service import BillingEngineService
from app.services.topup_service import TopupCheckoutService
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.billing_repository import SqliteBillingRepository
from app.storage.repository import SqliteBankingRepository


class _MockBillingGatewayState:
    def __init__(self) -> None:
        self.mode: str = "succeed"  # "succeed" | "decline" | "requires_action"
        self.charge_calls: list[dict] = []


def _start_mock_billing_gateway(state: _MockBillingGatewayState) -> tuple[ThreadingHTTPServer, int]:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: object) -> None:  # noqa: A002
            return

        def do_POST(self) -> None:  # noqa: N802
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8") if length else "{}"
            body = json.loads(raw)

            if self.path.endswith("/transactions/charge-token"):
                state.charge_calls.append(body)
                if state.mode == "requires_action":
                    resp = {
                        "status": "requires_action",
                        "result_code": "3DS_REQUIRED",
                        "gateway_transaction_id": f"TX-3DS-{len(state.charge_calls)}",
                        "message": "Customer SCA challenge required",
                        "challenge_url": "https://acs.sandbox.example.com/3ds",
                    }
                elif state.mode == "decline":
                    resp = {
                        "status": "failed",
                        "result_code": "101",
                        "gateway_transaction_id": f"TX-FAIL-{len(state.charge_calls)}",
                        "message": "Insufficient funds",
                    }
                else:
                    resp = {
                        "status": "succeeded",
                        "result_code": "00",
                        "gateway_transaction_id": f"TX-MIT-{len(state.charge_calls)}",
                        "message": "Authorised",
                    }
                encoded = json.dumps(resp).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(encoded)))
                self.end_headers()
                self.wfile.write(encoded)
                return

            self.send_response(404)
            self.end_headers()

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, port


class Phase4BillingEngineTests(unittest.TestCase):
    def setUp(self) -> None:
        self.gw_state = _MockBillingGatewayState()
        self.server, port = _start_mock_billing_gateway(self.gw_state)
        self.now = datetime(2026, 12, 4, 2, 0, 0, tzinfo=timezone.utc)

        self.gp_config = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret_unit_test",
            response_url="https://app.sandbox.example.com/topups/processing",
            status_url="https://api.sandbox.example.com/webhooks/globalpayments",
            base_url=f"http://127.0.0.1:{port}/pay",
            signature_algorithm="sha256",
            ideal_recurring_enabled=False,
            minor_unit_decimals={"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3},
            currency_rules={
                "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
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
        self.billing_repo = SqliteBillingRepository(self.banking_repo.conn)
        self.banking_repo.seed_account(account_id="acct-eur", user_id="user-1", currency="EUR", balance_minor=0)

        self.provider = GlobalPaymentsProvider(self.gp_config, clock=lambda: self.now)
        self.webhook_service = GlobalPaymentsWebhookService(
            provider=self.provider,
            repository=self.banking_repo,
            config=self.gp_config,
            billing_repository=self.billing_repo,
        )
        self.topup_service = TopupCheckoutService(
            provider=self.provider,
            repository=self.banking_repo,
            settings=self.settings,
        )
        self.billing_service = BillingEngineService(
            provider=self.provider,
            banking_repository=self.banking_repo,
            billing_repository=self.billing_repo,
            settings=self.settings,
        )

        self.free_plan = self.billing_repo.upsert_plan(code="free", name="Free Tier", interval="free")
        self.pro_plan = self.billing_repo.upsert_plan(code="pro_monthly", name="Pro Monthly", interval="monthly")
        self.billing_repo.upsert_plan_price(
            plan_id=self.pro_plan.id,
            currency="EUR",
            amount_minor=2_000,  # EUR 20.00 subtotal -> +21% VAT (420) = 2420
            vat_bps=2100,
        )

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()

    def test_first_payment_tokenizes_card_with_consent_and_generates_vat_pdf_on_renewal(self) -> None:
        # Must reject storing token without explicit consent
        with self.assertRaises(ValueError):
            self.billing_repo.save_payment_method(
                user_id="user-1",
                provider="globalpayments",
                token="tok_no_consent",
                payer_ref="payer_user-1",
                method="card",
                brand="VISA",
                last4="4242",
                exp_mmyy="1229",
                consent_given=False,
            )

        checkout = self.topup_service.initiate_checkout(
            user_id="user-1",
            amount_minor=2_420,
            currency="EUR",
            method="card",
            idempotency_key="cit-token-1",
            save_payment_method=True,
        )
        self.assertEqual(checkout.form_fields[HPP_FIELDS.card_storage_enable], "1")
        self.assertEqual(checkout.form_fields[HPP_FIELDS.stored_credential_initiator], "cardholder")
        self.assertEqual(checkout.form_fields[HPP_FIELDS.stored_credential_sequence], "first")

        # Simulate verified webhook returning SAVED_PMT_REF & SAVED_PAYER_REF
        ts = format_gp_timestamp(self.now)
        msg = "[ test system ] Authorised"
        sig = compute_hpp_response_signature(
            timestamp=ts,
            merchant_id=self.gp_config.merchant_id,
            order_id=checkout.order_id,
            result="00",
            message=msg,
            pasref="PASREF-CIT-1",
            authcode="112233",
            shared_secret=self.gp_config.shared_secret,
            algorithm="sha256",
        )
        self.webhook_service.process_status_update(
            payload={
                HPP_FIELDS.timestamp: ts,
                HPP_FIELDS.merchant_id: self.gp_config.merchant_id,
                HPP_FIELDS.order_id: checkout.order_id,
                HPP_FIELDS.amount: "2420",
                HPP_FIELDS.currency: "EUR",
                HPP_FIELDS.result: "00",
                HPP_FIELDS.message: msg,
                HPP_FIELDS.pasref: "PASREF-CIT-1",
                HPP_FIELDS.authcode: "112233",
                HPP_FIELDS.saved_pmt_ref: "gp_tok_card_abc123",
                HPP_FIELDS.saved_payer_ref: "payer_user-1",
                HPP_FIELDS.saved_pmt_type: "VISA",
                HPP_FIELDS.saved_pmt_digits: "424242xxxxxx4242",
                HPP_FIELDS.saved_pmt_expdate: "1229",
                HPP_FIELDS.signature_sha256: sig,
            },
            headers={},
        )

        methods = self.billing_repo.list_payment_methods("user-1")
        self.assertEqual(len(methods), 1)
        self.assertEqual(methods[0].token, "gp_tok_card_abc123")
        self.assertEqual(methods[0].last4, "4242")
        self.assertEqual(methods[0].brand, "VISA")

        # Create due subscription and run daily MIT billing
        sub = self.billing_repo.create_subscription(
            user_id="user-1",
            plan_id=self.pro_plan.id,
            payment_method_id=methods[0].id,
            currency="EUR",
            current_period_start=self.now - timedelta(days=30),
            current_period_end=self.now - timedelta(minutes=5),
        )
        summary = self.billing_service.run_daily_billing(now=self.now)
        self.assertEqual(summary.due_checked, 1)
        self.assertEqual(summary.renewed, 1)
        self.assertEqual(len(self.gw_state.charge_calls), 1)
        self.assertEqual(self.gw_state.charge_calls[0]["initiator"], "merchant")
        self.assertEqual(self.gw_state.charge_calls[0]["stored_credential_reason"], "recurring")
        self.assertEqual(self.gw_state.charge_calls[0]["amount"], "2420")

        updated_sub = self.billing_repo.get_subscription(sub.id)
        assert updated_sub is not None
        self.assertEqual(updated_sub.status, "active")
        self.assertEqual(updated_sub.retry_count, 0)
        self.assertTrue(updated_sub.current_period_end > self.now)

        overview = self.billing_service.get_billing_summary("user-1")
        self.assertEqual(len(overview["invoices"]), 1)
        inv = overview["invoices"][0]
        self.assertEqual(inv["subtotal_minor"], 2_000)
        self.assertEqual(inv["vat_minor"], 420)
        self.assertEqual(inv["total_minor"], 2_420)

        _, pdf_bytes = self.billing_service.get_invoice_pdf_bytes(user_id="user-1", invoice_id=inv["id"])
        self.assertTrue(pdf_bytes.startswith(b"%PDF-1.4"))
        self.assertIn(b"VAT \\(21.00%\\): EUR 4.20", pdf_bytes)
        self.assertIn(b"%%EOF", pdf_bytes)

    def test_renewal_retry_day_1_3_5_and_downgrade_after_7_day_grace(self) -> None:
        pm = self.billing_repo.save_payment_method(
            user_id="user-1",
            provider="globalpayments",
            token="gp_tok_retry_card",
            payer_ref="payer_user-1",
            method="card",
            brand="MASTERCARD",
            last4="9999",
            exp_mmyy="1028",
            consent_given=True,
        )
        sub = self.billing_repo.create_subscription(
            user_id="user-1",
            plan_id=self.pro_plan.id,
            payment_method_id=pm.id,
            currency="EUR",
            current_period_start=self.now - timedelta(days=30),
            current_period_end=self.now,
        )
        self.gw_state.mode = "decline"

        # Initial failure (Day 0) -> schedules retry #1 at +1 day, grace +7 days
        s0 = self.billing_service.run_daily_billing(now=self.now)
        self.assertEqual(s0.retried_past_due, 1)
        sub1 = self.billing_repo.get_subscription(sub.id)
        assert sub1 is not None
        self.assertEqual(sub1.status, "past_due")
        self.assertEqual(sub1.retry_count, 1)
        self.assertEqual(sub1.next_retry_at, self.now + timedelta(days=1))
        self.assertEqual(sub1.grace_until, self.now + timedelta(days=7))

        # Day 1 retry fails -> schedules retry #2 at +3 days from initial failure
        day1 = self.now + timedelta(days=1)
        self.billing_service.run_daily_billing(now=day1)
        sub2 = self.billing_repo.get_subscription(sub.id)
        assert sub2 is not None
        self.assertEqual(sub2.retry_count, 2)
        self.assertEqual(sub2.next_retry_at, self.now + timedelta(days=3))

        # Day 3 retry fails -> schedules retry #3 at +5 days from initial failure
        day3 = self.now + timedelta(days=3)
        self.billing_service.run_daily_billing(now=day3)
        sub3 = self.billing_repo.get_subscription(sub.id)
        assert sub3 is not None
        self.assertEqual(sub3.retry_count, 3)
        self.assertEqual(sub3.next_retry_at, self.now + timedelta(days=5))

        # Day 5 retry fails -> stays past_due until 7-day grace expires
        day5 = self.now + timedelta(days=5)
        self.billing_service.run_daily_billing(now=day5)
        sub4 = self.billing_repo.get_subscription(sub.id)
        assert sub4 is not None
        self.assertEqual(sub4.status, "past_due")
        self.assertEqual(sub4.next_retry_at, self.now + timedelta(days=7))

        # Day 7 grace expired -> downgraded to free plan + notification sent
        day7 = self.now + timedelta(days=7)
        s_end = self.billing_service.run_daily_billing(now=day7)
        self.assertEqual(s_end.downgraded, 1)
        sub_final = self.billing_repo.get_subscription(sub.id)
        assert sub_final is not None
        self.assertEqual(sub_final.status, "downgraded")
        self.assertEqual(sub_final.plan_id, self.free_plan.id)

        notes = self.billing_repo.list_notifications("user-1")
        self.assertTrue(any(n.notification_type == "subscription_downgraded" for n in notes))

    def test_sca_3ds_requires_action_sends_auth_link_and_webhook_reactivates(self) -> None:
        pm = self.billing_repo.save_payment_method(
            user_id="user-1",
            provider="globalpayments",
            token="gp_tok_3ds_card",
            payer_ref="payer_user-1",
            method="card",
            brand="VISA",
            last4="1111",
            exp_mmyy="0829",
            consent_given=True,
        )
        sub = self.billing_repo.create_subscription(
            user_id="user-1",
            plan_id=self.pro_plan.id,
            payment_method_id=pm.id,
            currency="EUR",
            current_period_start=self.now - timedelta(days=30),
            current_period_end=self.now,
        )
        self.gw_state.mode = "requires_action"

        s = self.billing_service.run_daily_billing(now=self.now)
        self.assertEqual(s.requires_action, 1)
        sub_after = self.billing_repo.get_subscription(sub.id)
        assert sub_after is not None
        self.assertEqual(sub_after.status, "requires_action")

        notes = self.billing_repo.list_notifications("user-1")
        sca_note = next(n for n in notes if n.notification_type == "sca_authentication_required")
        self.assertIsNotNone(sca_note.action_url)
        token = str(sca_note.action_url).rsplit("/", 1)[-1]

        # Customer starts CIT 3DS authentication flow using emailed token
        cit_session = self.billing_service.start_3ds_authentication(user_id="user-1", auth_token=token)
        self.assertEqual(cit_session.form_fields[HPP_FIELDS.amount], "2420")

        # Verified webhook settles 3DS payment -> invoice paid & subscription active
        ts = format_gp_timestamp(self.now)
        msg = "Authenticated"
        sig = compute_hpp_response_signature(
            timestamp=ts,
            merchant_id=self.gp_config.merchant_id,
            order_id=cit_session.order_id,
            result="00",
            message=msg,
            pasref="PASREF-3DS-OK",
            authcode="654321",
            shared_secret=self.gp_config.shared_secret,
            algorithm="sha256",
        )
        self.webhook_service.process_status_update(
            payload={
                HPP_FIELDS.timestamp: ts,
                HPP_FIELDS.merchant_id: self.gp_config.merchant_id,
                HPP_FIELDS.order_id: cit_session.order_id,
                HPP_FIELDS.amount: "2420",
                HPP_FIELDS.currency: "EUR",
                HPP_FIELDS.result: "00",
                HPP_FIELDS.message: msg,
                HPP_FIELDS.pasref: "PASREF-3DS-OK",
                HPP_FIELDS.authcode: "654321",
                HPP_FIELDS.signature_sha256: sig,
            },
            headers={},
        )
        sub_reactivated = self.billing_repo.get_subscription(sub.id)
        assert sub_reactivated is not None
        self.assertEqual(sub_reactivated.status, "active")

    def test_ideal_recurring_feature_flag_and_cancel_and_retokenize(self) -> None:
        # GP_IDEAL_RECURRING defaults to false
        with self.assertRaises(ProviderValidationError):
            self.billing_service.start_retokenize_checkout(
                user_id="user-1",
                currency="EUR",
                method="ideal",
                consent_given=True,
            )
        with self.assertRaises(ProviderValidationError):
            self.provider.charge_stored_method(
                order_id="SUB-IDEAL-BLOCK",
                payment_method_token="tok_ideal_1",
                customer_ref="payer_1",
                amount_minor=1000,
                currency="EUR",
                idempotency_key="idem-ideal-block",
                method="ideal",
            )

        # Enabled behind GP_IDEAL_RECURRING=true succeeds
        enabled_cfg = GlobalPaymentsConfig(**{**self.gp_config.__dict__, "ideal_recurring_enabled": True})
        enabled_provider = GlobalPaymentsProvider(enabled_cfg, clock=lambda: self.now)
        res = enabled_provider.charge_stored_method(
            order_id="SUB-IDEAL-OK",
            payment_method_token="tok_ideal_1",
            customer_ref="payer_1",
            amount_minor=1000,
            currency="EUR",
            idempotency_key="idem-ideal-ok",
            method="ideal",
        )
        self.assertEqual(res.status, "succeeded")

        # Cancel at period end cancels when due
        pm = self.billing_repo.save_payment_method(
            user_id="user-1",
            provider="globalpayments",
            token="gp_tok_cancel_test",
            payer_ref="payer_user-1",
            method="card",
            brand="VISA",
            last4="0004",
            exp_mmyy="0530",
            consent_given=True,
        )
        sub = self.billing_repo.create_subscription(
            user_id="user-1",
            plan_id=self.pro_plan.id,
            payment_method_id=pm.id,
            currency="EUR",
            current_period_start=self.now - timedelta(days=30),
            current_period_end=self.now,
        )
        canceled_req = self.billing_service.cancel_subscription(user_id="user-1", subscription_id=sub.id)
        self.assertTrue(canceled_req.cancel_at_period_end)
        s_cancel = self.billing_service.run_daily_billing(now=self.now)
        self.assertEqual(s_cancel.canceled, 1)
        self.assertEqual(self.billing_repo.get_subscription(sub.id).status, "canceled")  # type: ignore[union-attr]

        # Re-tokenize checkout for cards
        retok = self.billing_service.start_retokenize_checkout(
            user_id="user-1",
            currency="EUR",
            method="card",
            consent_given=True,
        )
        self.assertEqual(retok.form_fields[HPP_FIELDS.card_storage_enable], "1")


if __name__ == "__main__":
    unittest.main()
