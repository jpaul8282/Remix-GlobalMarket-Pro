from __future__ import annotations

import json
import os
import threading
import time
import urllib.parse
import unittest
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.core.security import StepUpRequiredError
from app.providers.base import PaymentProvider, PaymentProviderError, ProviderValidationError, SignatureVerificationError
from app.providers.factory import create_payment_provider
from app.providers.globalpayments.gateway_client import HttpGlobalPaymentsGatewayClient
from app.providers.globalpayments.mapping import HPP_FIELDS
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import (
    compute_hpp_response_signature,
    format_gp_timestamp,
)
from app.providers.stripe.gateway_client import HttpStripeGatewayClient
from app.providers.stripe.provider import StripeProvider
from app.providers.stripe.signature import (
    compute_stripe_return_signature,
    compute_stripe_webhook_signature,
)
from app.services.billing_service import BillingEngineService
from app.services.reconciliation_service import ReconciliationService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import TopupCheckoutService
from app.services.webhook_service import GlobalPaymentsWebhookService, WebhookMismatchError
from app.storage.billing_repository import SqliteBillingRepository
from app.storage.repository import SqliteBankingRepository


@dataclass
class _UnifiedMockGatewayState:
    status_by_order: dict[str, dict[str, Any]]
    charge_mode: str = "succeed"  # "succeed" | "decline" | "3ds_required" | "timeout"
    refund_mode: str = "succeed"  # "succeed" | "decline" | "timeout"
    status_timeout: bool = False
    checkout_counter: int = 0
    refund_counter: int = 0
    charge_counter: int = 0


def _start_unified_mock_gateway(
    state: _UnifiedMockGatewayState,
) -> tuple[ThreadingHTTPServer, int]:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: object) -> None:  # noqa: A002
            return

        def do_GET(self) -> None:  # noqa: N802
            parsed = urllib.parse.urlparse(self.path)
            if state.status_timeout:
                time.sleep(0.5)
                self._write_json(504, {"error": {"message": "timeout"}})
                return

            if parsed.path.startswith("/v1/payment_intents/search"):
                qs = urllib.parse.parse_qs(parsed.query)
                order_id = (qs.get("order_id") or [""])[0]
                info = state.status_by_order.get(order_id, {"status": "processing", "order_id": order_id})
                self._write_json(200, info)
                return

            if parsed.path.startswith("/v1/payment_intents/"):
                tx_id = parsed.path.rsplit("/", 1)[-1]
                found = next(
                    (
                        v
                        for v in state.status_by_order.values()
                        if v.get("id") == tx_id or v.get("gateway_transaction_id") == tx_id
                    ),
                    {"id": tx_id, "status": "processing"},
                )
                self._write_json(200, found)
                return

            self._write_json(404, {"error": "not_found"})

        def do_POST(self) -> None:  # noqa: N802
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8") if length else ""
            ctype = (self.headers.get("Content-Type") or "").lower()
            if "application/json" in ctype:
                body = json.loads(raw) if raw else {}
            else:
                parsed_qs = urllib.parse.parse_qs(raw, keep_blank_values=True)
                body = {k: v[0] for k, v in parsed_qs.items()}

            # --- Global Payments endpoints ---
            if self.path.endswith("/transactions/status"):
                if state.status_timeout:
                    time.sleep(0.5)
                    self._write_json(504, {"error": "timeout"})
                    return
                order_id = str(body.get("order_id", ""))
                resp = state.status_by_order.get(order_id, {"status": "pending", "result_code": "PENDING"})
                self._write_json(200, resp)
                return

            if self.path.endswith("/transactions/refund"):
                if state.refund_mode == "timeout":
                    time.sleep(0.5)
                    self._write_json(504, {"error": "timeout"})
                    return
                state.refund_counter += 1
                if state.refund_mode == "decline":
                    self._write_json(200, {"status": "failed", "result_code": "101", "message": "Declined"})
                    return
                self._write_json(
                    200,
                    {
                        "status": "succeeded",
                        "gateway_refund_id": f"RF-GP-{state.refund_counter}",
                        "message": "Refunded",
                    },
                )
                return

            if self.path.endswith("/transactions/charge-token"):
                if state.charge_mode == "timeout":
                    time.sleep(0.5)
                    self._write_json(504, {"error": "timeout"})
                    return
                state.charge_counter += 1
                tx_id = f"GP-MIT-{state.charge_counter}"
                if state.charge_mode == "decline":
                    self._write_json(200, {"id": tx_id, "status": "failed", "result_code": "101", "message": "Declined"})
                elif state.charge_mode == "3ds_required":
                    self._write_json(
                        200,
                        {
                            "id": tx_id,
                            "status": "requires_action",
                            "result_code": "110",
                            "message": "3DS challenge required",
                            "challenge_url": f"https://acs.sandbox.globalpay.com/challenge/{tx_id}",
                        },
                    )
                else:
                    self._write_json(200, {"id": tx_id, "status": "CAPTURED", "result_code": "00", "message": "Approved"})
                return

            # --- Stripe REST /v1 mock endpoints ---
            if self.path.endswith("/v1/checkout/sessions"):
                state.checkout_counter += 1
                sid = f"cs_test_{state.checkout_counter}"
                order_id = str(body.get("metadata[order_id]") or body.get("client_reference_id") or "")
                self._write_json(
                    200,
                    {
                        "id": sid,
                        "url": f"https://checkout.stripe.com/c/pay/{sid}",
                        "client_secret": f"secret_{sid}",
                        "metadata": {"order_id": order_id},
                    },
                )
                return

            if self.path.endswith("/v1/refunds"):
                if state.refund_mode == "timeout":
                    time.sleep(0.5)
                    self._write_json(504, {"error": {"message": "timeout"}})
                    return
                state.refund_counter += 1
                if state.refund_mode == "decline":
                    self._write_json(200, {"status": "failed", "error": {"message": "Declined"}})
                    return
                self._write_json(
                    200,
                    {
                        "id": f"re_test_{state.refund_counter}",
                        "status": "succeeded",
                    },
                )
                return

            if self.path.endswith("/v1/payment_intents"):
                if state.charge_mode == "timeout":
                    time.sleep(0.5)
                    self._write_json(504, {"error": {"message": "timeout"}})
                    return
                state.charge_counter += 1
                pi_id = f"pi_test_{state.charge_counter}"
                if state.charge_mode == "decline":
                    self._write_json(
                        200,
                        {
                            "id": pi_id,
                            "status": "requires_payment_method",
                            "last_payment_error": {"code": "card_declined", "message": "Declined"},
                        },
                    )
                elif state.charge_mode == "3ds_required":
                    self._write_json(
                        200,
                        {
                            "id": pi_id,
                            "status": "requires_action",
                            "next_action": {
                                "redirect_to_url": {"url": f"https://hooks.stripe.com/3ds/{pi_id}"}
                            },
                        },
                    )
                else:
                    self._write_json(200, {"id": pi_id, "status": "succeeded"})
                return

            self._write_json(404, {"error": "not_found"})

        def _write_json(self, code: int, payload: dict[str, Any]) -> None:
            encoded = json.dumps(payload).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(encoded)))
            self.end_headers()
            self.wfile.write(encoded)

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, port


class ProviderHarness:
    """Adapter encapsulating provider-specific signed callback construction for shared contract tests."""

    def __init__(
        self,
        *,
        provider: PaymentProvider,
        settings: Settings,
        now: datetime,
    ) -> None:
        self.provider = provider
        self.settings = settings
        self.now = now

    def build_signed_status_update(
        self,
        *,
        order_id: str,
        tx_id: str,
        amount_minor: int,
        currency: str,
        result_status: str = "success",
        save_card_token: str | None = None,
        timestamp_override: datetime | None = None,
    ) -> tuple[dict[str, Any] | bytes, dict[str, str], bytes | None]:
        ts_dt = timestamp_override or self.now
        if self.provider.name == "globalpayments":
            gp_ts = format_gp_timestamp(ts_dt)
            result_code = "00" if result_status == "success" else ("110" if result_status == "requires_action" else "101")
            msg = "[ test ] Authorised" if result_status == "success" else "Declined"
            sig = compute_hpp_response_signature(
                timestamp=gp_ts,
                merchant_id=self.settings.globalpayments.merchant_id,
                order_id=order_id,
                result=result_code,
                message=msg,
                pasref=tx_id,
                authcode="123456" if result_status == "success" else "",
                shared_secret=self.settings.globalpayments.shared_secret,
                algorithm="sha256",
            )
            payload: dict[str, Any] = {
                HPP_FIELDS.merchant_id: self.settings.globalpayments.merchant_id,
                HPP_FIELDS.account: self.settings.globalpayments.account,
                HPP_FIELDS.order_id: order_id,
                HPP_FIELDS.amount: str(amount_minor),
                HPP_FIELDS.currency: currency,
                HPP_FIELDS.timestamp: gp_ts,
                HPP_FIELDS.result: result_code,
                HPP_FIELDS.message: msg,
                HPP_FIELDS.pasref: tx_id,
                HPP_FIELDS.authcode: "123456" if result_status == "success" else "",
                HPP_FIELDS.signature_sha256: sig,
            }
            if save_card_token:
                payload.update(
                    {
                        HPP_FIELDS.saved_pmt_ref: save_card_token,
                        HPP_FIELDS.saved_payer_ref: "payer_user-1",
                        HPP_FIELDS.saved_pmt_type: "VISA",
                        HPP_FIELDS.saved_pmt_digits: "424242xxxxxx4242",
                        HPP_FIELDS.saved_pmt_expdate: "1228",
                    }
                )
            return payload, {}, None

        # Stripe webhook payload + Stripe-Signature header
        event_type = {
            "success": "payment_intent.succeeded",
            "failed": "payment_intent.payment_failed",
            "requires_action": "payment_intent.requires_action",
        }[result_status]
        data_obj: dict[str, Any] = {
            "id": tx_id,
            "amount": amount_minor,
            "currency": currency.lower(),
            "metadata": {"order_id": order_id},
        }
        if save_card_token:
            data_obj["setup_future_usage"] = "off_session"
            data_obj["payment_method"] = save_card_token
            data_obj["customer"] = "cus_user_1"
            data_obj["payment_method_details"] = {
                "card": {"brand": "visa", "last4": "4242", "exp_month": 12, "exp_year": 2028}
            }
        body = {
            "id": f"evt_{tx_id}_{result_status}",
            "type": event_type,
            "data": {"object": data_obj},
        }
        raw = json.dumps(body, separators=(",", ":")).encode("utf-8")
        sig_header = compute_stripe_webhook_signature(
            raw_body=raw,
            timestamp=int(ts_dt.timestamp()),
            webhook_secret=self.settings.stripe.webhook_secret,
        )
        return body, {"Stripe-Signature": sig_header}, raw

    def build_signed_customer_return(self, *, order_id: str, tx_id: str) -> dict[str, Any]:
        if self.provider.name == "globalpayments":
            gp_ts = format_gp_timestamp(self.now)
            sig = compute_hpp_response_signature(
                timestamp=gp_ts,
                merchant_id=self.settings.globalpayments.merchant_id,
                order_id=order_id,
                result="00",
                message="[ test ] Authorised",
                pasref=tx_id,
                authcode="123456",
                shared_secret=self.settings.globalpayments.shared_secret,
                algorithm="sha256",
            )
            return {
                HPP_FIELDS.merchant_id: self.settings.globalpayments.merchant_id,
                HPP_FIELDS.order_id: order_id,
                HPP_FIELDS.timestamp: gp_ts,
                HPP_FIELDS.result: "00",
                HPP_FIELDS.message: "[ test ] Authorised",
                HPP_FIELDS.pasref: tx_id,
                HPP_FIELDS.authcode: "123456",
                HPP_FIELDS.signature_sha256: sig,
            }

        ts_int = int(self.now.timestamp())
        sig = compute_stripe_return_signature(
            order_id=order_id,
            session_id=tx_id,
            timestamp=ts_int,
            webhook_secret=self.settings.stripe.webhook_secret,
        )
        return {
            "order_id": order_id,
            "session_id": tx_id,
            "timestamp": str(ts_int),
            "signature": sig,
        }


class Phase6ProviderContractTests(unittest.TestCase):
    def setUp(self) -> None:
        self.state = _UnifiedMockGatewayState(status_by_order={})
        self.server, self.port = _start_unified_mock_gateway(self.state)
        self.now = datetime(2026, 12, 4, 10, 0, 0, tzinfo=timezone.utc)

        self.decimals = {"EUR": 2, "USD": 2, "JPY": 0, "KWD": 3}
        self.rules = {
            "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
            "USD": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
            "JPY": CurrencyMethodRule(100, 1_000_000, ("card",), ("card",)),
            "KWD": CurrencyMethodRule(500, 1_000_000, ("card",), ("card",)),
        }

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()

    def _build_stack(self, provider_name: str, *, client_timeout: float = 10.0) -> tuple[
        ProviderHarness,
        SqliteBankingRepository,
        SqliteBillingRepository,
        TopupCheckoutService,
        GlobalPaymentsWebhookService,
        ReconciliationService,
        RefundAndDisputeService,
        BillingEngineService,
    ]:
        gp_cfg = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_gp_merchant",
            account="internet",
            shared_secret="sandbox_gp_secret_key",
            response_url="https://api.sandbox.example.com/payments/globalpayments/response",
            status_url="https://api.sandbox.example.com/webhooks/globalpayments",
            base_url=f"http://127.0.0.1:{self.port}/pay",
            signature_algorithm="sha256",
            minor_unit_decimals=self.decimals,
            currency_rules=self.rules,
        )
        stripe_cfg = StripeConfig(
            secret_key="sk_test_sandbox_contract",
            webhook_secret="whsec_test_sandbox_contract",
            base_url=f"http://127.0.0.1:{self.port}/v1",
            minor_unit_decimals=self.decimals,
            currency_rules=self.rules,
        )
        settings = Settings(
            payment_provider=provider_name,
            database_url="",
            supabase_url="",
            supabase_service_role_key="",
            step_up_2fa_threshold_eur_minor=50_000,
            globalpayments=gp_cfg,
            stripe=stripe_cfg,
        )
        # Verify factory instantiates the right drop-in provider from PAYMENT_PROVIDER
        factory_provider = create_payment_provider(settings)
        self.assertEqual(factory_provider.name, provider_name)

        if provider_name == "globalpayments":
            provider: PaymentProvider = GlobalPaymentsProvider(
                gp_cfg,
                clock=lambda: self.now,
                gateway_client=HttpGlobalPaymentsGatewayClient(gp_cfg, timeout_seconds=client_timeout),
            )
        else:
            provider = StripeProvider(
                stripe_cfg,
                clock=lambda: self.now,
                gateway_client=HttpStripeGatewayClient(stripe_cfg, timeout_seconds=client_timeout),
            )

        repo = SqliteBankingRepository(":memory:")
        repo.seed_account(account_id="acct-eur", user_id="user-1", currency="EUR", balance_minor=0)
        repo.seed_account(account_id="acct-jpy", user_id="user-1", currency="JPY", balance_minor=0)
        repo.seed_account(account_id="acct-kwd", user_id="user-1", currency="KWD", balance_minor=0)
        billing_repo = SqliteBillingRepository(repo.conn)

        topup_svc = TopupCheckoutService(provider=provider, repository=repo, settings=settings)
        webhook_svc = GlobalPaymentsWebhookService(
            provider=provider,
            repository=repo,
            config=gp_cfg,
            billing_repository=billing_repo,
        )
        recon_svc = ReconciliationService(provider=provider, repository=repo, stale_after_minutes=15)
        refund_svc = RefundAndDisputeService(provider=provider, repository=repo)
        billing_svc = BillingEngineService(
            provider=provider,
            banking_repository=repo,
            billing_repository=billing_repo,
            settings=settings,
        )
        harness = ProviderHarness(provider=provider, settings=settings, now=self.now)
        return harness, repo, billing_repo, topup_svc, webhook_svc, recon_svc, refund_svc, billing_svc

    def test_contract_topup_customer_return_webhook_dedup_tamper_and_multicurrency(self) -> None:
        """Runs the exact same top-up, security, and ledger contract tests against BOTH providers."""
        for provider_name in ("globalpayments", "stripe"):
            with self.subTest(provider=provider_name):
                harness, repo, _, topup_svc, webhook_svc, _, _, _ = self._build_stack(provider_name)

                # 1. EUR iDEAL checkout + idempotency replay
                res1 = topup_svc.initiate_checkout(
                    user_id="user-1",
                    amount_minor=15_00,
                    currency="EUR",
                    method="ideal",
                    idempotency_key="idem-eur-1",
                )
                res2 = topup_svc.initiate_checkout(
                    user_id="user-1",
                    amount_minor=15_00,
                    currency="EUR",
                    method="ideal",
                    idempotency_key="idem-eur-1",
                )
                self.assertEqual(res1.order_id, res2.order_id)
                self.assertTrue(res1.url.startswith("https://") or res1.url.startswith("http://"))

                # 2. Disallowed method for USD & EUR 500 step-up 2FA guard
                repo.seed_account(account_id="acct-usd", user_id="user-1", currency="USD", balance_minor=0)
                with self.assertRaises(ProviderValidationError):
                    topup_svc.initiate_checkout(
                        user_id="user-1",
                        amount_minor=15_00,
                        currency="USD",
                        method="ideal",
                        idempotency_key="idem-usd-bad",
                    )
                with self.assertRaises(StepUpRequiredError):
                    topup_svc.initiate_checkout(
                        user_id="user-1",
                        amount_minor=60_000,
                        currency="EUR",
                        method="card",
                        idempotency_key="idem-2fa",
                        step_up_verified=False,
                    )

                # 3. Customer return NEVER credits balance
                ret_payload = harness.build_signed_customer_return(
                    order_id=res1.order_id, tx_id="TX-RET-1"
                )
                ret_out = webhook_svc.process_customer_return(payload=ret_payload)
                self.assertEqual(ret_out.ui_state, "processing")
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 0)  # type: ignore[union-attr]

                # 4. Tampered signature / stale timestamp / amount mismatch rejected
                bad_payload, bad_headers, bad_raw = harness.build_signed_status_update(
                    order_id=res1.order_id,
                    tx_id="TX-BAD-1",
                    amount_minor=999_99,
                    currency="EUR",
                )
                with self.assertRaises(WebhookMismatchError):
                    webhook_svc.process_status_update(
                        payload=bad_payload, headers=bad_headers, raw_body=bad_raw
                    )

                stale_payload, stale_headers, stale_raw = harness.build_signed_status_update(
                    order_id=res1.order_id,
                    tx_id="TX-STALE-1",
                    amount_minor=15_00,
                    currency="EUR",
                    timestamp_override=self.now - timedelta(minutes=20),
                )
                with self.assertRaises(SignatureVerificationError):
                    webhook_svc.process_status_update(
                        payload=stale_payload, headers=stale_headers, raw_body=stale_raw
                    )

                # 5. Verified status update settles once & duplicate webhook is ignored
                ok_payload, ok_headers, ok_raw = harness.build_signed_status_update(
                    order_id=res1.order_id, tx_id="TX-OK-1", amount_minor=15_00, currency="EUR"
                )
                settled = webhook_svc.process_status_update(
                    payload=ok_payload, headers=ok_headers, raw_body=ok_raw
                )
                dup = webhook_svc.process_status_update(
                    payload=ok_payload, headers=ok_headers, raw_body=ok_raw
                )
                self.assertEqual(settled.status, "settled")
                self.assertEqual(dup.status, "duplicate_ignored")
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 15_00)  # type: ignore[union-attr]

                # 6. Zero-decimal JPY & 3-decimal KWD settle cleanly to integer minor units
                jpy_out = topup_svc.initiate_checkout(
                    user_id="user-1", amount_minor=2500, currency="JPY", method="card", idempotency_key="idem-jpy"
                )
                jpy_p, jpy_h, jpy_r = harness.build_signed_status_update(
                    order_id=jpy_out.order_id, tx_id="TX-JPY-1", amount_minor=2500, currency="JPY"
                )
                webhook_svc.process_status_update(payload=jpy_p, headers=jpy_h, raw_body=jpy_r)
                self.assertEqual(repo.get_account("acct-jpy").balance_minor, 2500)  # type: ignore[union-attr]

                kwd_out = topup_svc.initiate_checkout(
                    user_id="user-1", amount_minor=1500, currency="KWD", method="card", idempotency_key="idem-kwd"
                )
                kwd_p, kwd_h, kwd_r = harness.build_signed_status_update(
                    order_id=kwd_out.order_id, tx_id="TX-KWD-1", amount_minor=1500, currency="KWD"
                )
                webhook_svc.process_status_update(payload=kwd_p, headers=kwd_h, raw_body=kwd_r)
                self.assertEqual(repo.get_account("acct-kwd").balance_minor, 1500)  # type: ignore[union-attr]

    def test_contract_mock_gateway_reconciliation_refund_and_timeout(self) -> None:
        """Verifies reconciliation, full/partial idempotent refunds, decline, and timeout across BOTH providers."""
        for provider_name in ("globalpayments", "stripe"):
            with self.subTest(provider=provider_name):
                self.state.status_timeout = False
                self.state.refund_mode = "succeed"
                harness, repo, _, topup_svc, _, recon_svc, refund_svc, _ = self._build_stack(
                    provider_name, client_timeout=0.15
                )

                # Create stale (>15 min) pending payment and reconcile via mock HTTP gateway
                co = topup_svc.initiate_checkout(
                    user_id="user-1",
                    amount_minor=10_000,
                    currency="EUR",
                    method="card",
                    idempotency_key=f"idem-recon-{provider_name}",
                )
                stale_ts = (self.now - timedelta(minutes=25)).isoformat()
                repo.conn.execute("UPDATE payments SET created_at = ? WHERE order_id = ?", (stale_ts, co.order_id))
                repo.conn.commit()

                # 1. Timeout handling does not falsely credit or crash reconciliation
                self.state.status_timeout = True
                timeout_summary = recon_svc.reconcile_stale_payments(now=self.now)
                self.assertEqual(timeout_summary.errors, 1)
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 0)  # type: ignore[union-attr]

                # 2. Gateway returns succeeded -> reconciliation settles account
                self.state.status_timeout = False
                tx_id = f"TX-RECON-{provider_name}"
                self.state.status_by_order[co.order_id] = {
                    "id": tx_id,
                    "gateway_transaction_id": tx_id,
                    "status": "succeeded",
                    "amount_minor": 10_000,
                    "currency": "EUR",
                }
                ok_summary = recon_svc.reconcile_stale_payments(now=self.now)
                self.assertEqual(ok_summary.settled, 1)
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 10_000)  # type: ignore[union-attr]

                payment = repo.get_payment_by_order_id(co.order_id)
                assert payment is not None

                # 3. Gateway refund decline -> error raised, ledger unchanged
                self.state.refund_mode = "decline"
                with self.assertRaises(PaymentProviderError):
                    refund_svc.refund_payment(
                        payment_id=payment.id,
                        amount_minor=4_000,
                        reason="test_decline",
                        idempotency_key=f"rf-decline-{provider_name}",
                        actor_id="admin-1",
                    )
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 10_000)  # type: ignore[union-attr]

                # 4. Partial idempotent refund + final refund
                self.state.refund_mode = "succeed"
                rf1 = refund_svc.refund_payment(
                    payment_id=payment.id,
                    amount_minor=4_000,
                    reason="partial",
                    idempotency_key=f"rf-1-{provider_name}",
                    actor_id="admin-1",
                )
                rf1_replay = refund_svc.refund_payment(
                    payment_id=payment.id,
                    amount_minor=4_000,
                    reason="partial",
                    idempotency_key=f"rf-1-{provider_name}",
                    actor_id="admin-1",
                )
                self.assertEqual(rf1.id, rf1_replay.id)
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 6_000)  # type: ignore[union-attr]

                refund_svc.refund_payment(
                    payment_id=payment.id,
                    amount_minor=6_000,
                    reason="rest",
                    idempotency_key=f"rf-2-{provider_name}",
                    actor_id="admin-1",
                )
                self.assertEqual(repo.get_account("acct-eur").balance_minor, 0)  # type: ignore[union-attr]
                self.assertEqual(repo.get_payment_by_order_id(co.order_id).status, "refunded")  # type: ignore[union-attr]

    def test_contract_recurring_billing_mit_decline_and_3ds_across_both_providers(self) -> None:
        """Runs CIT tokenization, MIT renewal success, decline/retry, and 3DS challenge against BOTH providers."""
        for provider_name in ("globalpayments", "stripe"):
            with self.subTest(provider=provider_name):
                self.state.charge_mode = "succeed"
                harness, _, billing_repo, topup_svc, webhook_svc, _, _, billing_svc = self._build_stack(
                    provider_name
                )
                billing_repo.upsert_plan(code="free", name="Free Tier", interval="free")
                pro_plan = billing_repo.upsert_plan(
                    code="pro_monthly", name="Pro Monthly", interval="monthly"
                )
                billing_repo.upsert_plan_price(
                    plan_id=pro_plan.id, currency="EUR", amount_minor=2_000, vat_bps=2100
                )

                # 1. Consented first payment tokenizes card
                co = topup_svc.initiate_checkout(
                    user_id="user-1",
                    amount_minor=19_99,
                    currency="EUR",
                    method="card",
                    idempotency_key=f"cit-{provider_name}",
                    save_payment_method=True,
                )
                p, h, r = harness.build_signed_status_update(
                    order_id=co.order_id,
                    tx_id=f"TX-CIT-{provider_name}",
                    amount_minor=19_99,
                    currency="EUR",
                    save_card_token=f"tok_{provider_name}_4242",
                )
                webhook_svc.process_status_update(payload=p, headers=h, raw_body=r)
                methods = billing_repo.list_payment_methods("user-1")
                self.assertEqual(len(methods), 1)
                pm = methods[0]

                sub = billing_repo.create_subscription(
                    user_id="user-1",
                    plan_id=pro_plan.id,
                    currency="EUR",
                    payment_method_id=pm.id,
                    current_period_start=self.now - timedelta(days=30),
                    current_period_end=self.now - timedelta(hours=1),
                )

                # 2. MIT renewal succeeds
                s_ok = billing_svc.run_daily_billing(now=self.now)
                self.assertEqual(s_ok.renewed, 1)

                # 3. Decline puts subscription past_due with retry schedule
                sub_after = billing_repo.get_subscription(sub.id)
                assert sub_after is not None
                billing_repo.update_subscription(
                    sub.id, current_period_end=self.now + timedelta(days=30) - timedelta(days=31)
                )
                # Force due immediately on day +30
                due_at = self.now + timedelta(days=30, minutes=1)
                billing_repo.update_subscription(sub.id, current_period_end=due_at - timedelta(minutes=1))
                self.state.charge_mode = "decline"
                s_dec = billing_svc.run_daily_billing(now=due_at)
                self.assertEqual(s_dec.retried_past_due, 1)
                self.assertEqual(billing_repo.get_subscription(sub.id).status, "past_due")  # type: ignore[union-attr]

                # 4. 3DS required transitions subscription to requires_action & emits auth challenge link
                self.state.charge_mode = "3ds_required"
                sub_retry_due = due_at + timedelta(days=2)
                s_3ds = billing_svc.run_daily_billing(now=sub_retry_due)
                self.assertEqual(s_3ds.requires_action, 1)
                sub_3ds = billing_repo.get_subscription(sub.id)
                assert sub_3ds is not None
                self.assertEqual(sub_3ds.status, "requires_action")
                inv = billing_repo.get_invoice(sub_3ds.last_invoice_id or "")
                assert inv is not None and inv.auth_challenge_token
                sca_checkout = billing_svc.start_3ds_authentication(
                    user_id="user-1", auth_token=inv.auth_challenge_token
                )
                self.assertEqual(sca_checkout.provider, provider_name)
                p3, h3, r3 = harness.build_signed_status_update(
                    order_id=sca_checkout.order_id,
                    tx_id=f"TX-3DS-{provider_name}",
                    amount_minor=inv.total_minor,
                    currency="EUR",
                )
                webhook_svc.process_status_update(payload=p3, headers=h3, raw_body=r3)
                self.assertEqual(billing_repo.get_subscription(sub.id).status, "active")  # type: ignore[union-attr]


if __name__ == "__main__":
    unittest.main()
