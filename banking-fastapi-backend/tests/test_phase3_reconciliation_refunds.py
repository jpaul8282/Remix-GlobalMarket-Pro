from __future__ import annotations

import json
import threading
import unittest
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig
from app.providers.base import PaymentProviderError, ProviderValidationError
from app.providers.globalpayments.mapping import HPP_FIELDS
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import compute_hpp_response_signature, format_gp_timestamp
from app.services.reconciliation_service import ReconciliationService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import IdempotencyConflictError, IdempotencyMissingError
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.repository import SqliteBankingRepository


class _MockGatewayState:
    def __init__(self) -> None:
        self.status_by_order: dict[str, dict] = {}
        self.refund_mode: str = "succeed"  # "succeed" | "decline" | "error_504"
        self.status_calls: list[str] = []
        self.refund_calls: list[dict] = []


def _start_mock_gateway(state: _MockGatewayState) -> tuple[ThreadingHTTPServer, int]:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: object) -> None:  # noqa: A002
            return

        def do_POST(self) -> None:  # noqa: N802
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8") if length else "{}"
            body = json.loads(raw)

            if self.path.endswith("/transactions/status"):
                order_id = str(body.get("order_id", ""))
                state.status_calls.append(order_id)
                resp = state.status_by_order.get(order_id, {"status": "pending", "result_code": "PENDING"})
                http_code = int(resp.get("_http_status", 200))
                payload = {k: v for k, v in resp.items() if k != "_http_status"}
                self._write_json(http_code, payload)
                return

            if self.path.endswith("/transactions/refund"):
                state.refund_calls.append(body)
                if state.refund_mode == "error_504":
                    self._write_json(504, {"error": "gateway_timeout"})
                    return
                if state.refund_mode == "decline":
                    self._write_json(
                        200,
                        {"status": "failed", "result_code": "101", "message": "Declined by issuer"},
                    )
                    return
                self._write_json(
                    200,
                    {
                        "status": "succeeded",
                        "gateway_refund_id": f"RF-GW-{len(state.refund_calls)}",
                        "message": "Refund processed",
                    },
                )
                return

            self._write_json(404, {"error": "not_found"})

        def _write_json(self, code: int, payload: dict) -> None:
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


class Phase3ReconciliationRefundsTests(unittest.TestCase):
    def setUp(self) -> None:
        self.state = _MockGatewayState()
        self.server, port = _start_mock_gateway(self.state)
        self.now = datetime(2026, 12, 3, 21, 0, 0, tzinfo=timezone.utc)

        self.config = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret_unit_test",
            base_url=f"http://127.0.0.1:{port}/pay",
            signature_algorithm="sha256",
            minor_unit_decimals={"EUR": 2, "USD": 2, "JPY": 0, "KWD": 3},
            currency_rules={
                "EUR": CurrencyMethodRule(100, 1_000_000, ("card", "ideal"), ("card",)),
            },
        )
        self.repo = SqliteBankingRepository(":memory:")
        self.repo.seed_account(account_id="acct-eur", user_id="user-1", currency="EUR", balance_minor=0)
        self.provider = GlobalPaymentsProvider(self.config, clock=lambda: self.now)
        self.recon_service = ReconciliationService(
            provider=self.provider,
            repository=self.repo,
            stale_after_minutes=15,
        )
        self.refund_service = RefundAndDisputeService(
            provider=self.provider,
            repository=self.repo,
        )
        self.webhook_service = GlobalPaymentsWebhookService(
            provider=self.provider,
            repository=self.repo,
            config=self.config,
        )

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()

    def _age_payment(self, order_id: str, minutes_ago: int) -> None:
        ts = (self.now - timedelta(minutes=minutes_ago)).isoformat()
        self.repo.conn.execute(
            "UPDATE payments SET created_at = ?, updated_at = ? WHERE order_id = ?",
            (ts, ts, order_id),
        )
        self.repo.conn.commit()

    def test_reconciliation_handles_stale_settled_failed_timeout_and_skips_fresh(self) -> None:
        self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-FRESH",
            amount_minor=1_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-fresh",
        )
        self._age_payment("ORD-FRESH", 5)

        self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-STALE-OK",
            amount_minor=10_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-stale-ok",
        )
        self._age_payment("ORD-STALE-OK", 25)

        self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-STALE-FAIL",
            amount_minor=4_000,
            currency="EUR",
            method="ideal",
            idempotency_key="idem-stale-fail",
        )
        self._age_payment("ORD-STALE-FAIL", 30)

        self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-STALE-504",
            amount_minor=3_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-stale-504",
        )
        self._age_payment("ORD-STALE-504", 40)

        self.state.status_by_order = {
            "ORD-STALE-OK": {
                "status": "succeeded",
                "gateway_transaction_id": "PASREF-RECON-OK",
                "amount": "10000",
                "currency": "EUR",
                "result_code": "00",
            },
            "ORD-STALE-FAIL": {
                "status": "failed",
                "gateway_transaction_id": "PASREF-RECON-FAIL",
                "result_code": "101",
                "message": "Declined",
            },
            "ORD-STALE-504": {
                "_http_status": 504,
                "error": "upstream timeout",
            },
        }

        summary = self.recon_service.reconcile_stale_payments(now=self.now)
        self.assertEqual(summary.checked, 3)
        self.assertEqual(summary.settled, 1)
        self.assertEqual(summary.failed, 1)
        self.assertEqual(summary.errors, 1)
        self.assertNotIn("ORD-FRESH", self.state.status_calls)

        acct = self.repo.get_account("acct-eur")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 10_000)

        self.assertEqual(self.repo.get_payment_by_order_id("ORD-STALE-OK").status, "succeeded")  # type: ignore[union-attr]
        self.assertEqual(self.repo.get_payment_by_order_id("ORD-STALE-FAIL").status, "failed")  # type: ignore[union-attr]
        self.assertEqual(self.repo.get_payment_by_order_id("ORD-STALE-504").status, "pending")  # type: ignore[union-attr]
        self.assertEqual(self.repo.get_payment_by_order_id("ORD-FRESH").status, "pending")  # type: ignore[union-attr]

    def test_partial_full_and_idempotent_refunds_reverse_ledger_and_reject_overrefund(self) -> None:
        payment = self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-REFUND-1",
            amount_minor=10_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-ord-rf-1",
        )
        self.repo.apply_verified_topup_result(
            order_id="ORD-REFUND-1",
            gateway_transaction_id="PASREF-RF-1",
            result_status="success",
        )

        # Missing Idempotency-Key fails
        with self.assertRaises(IdempotencyMissingError):
            self.refund_service.refund_payment(
                payment_id=payment.id,
                amount_minor=2_000,
                reason="missing key",
                idempotency_key="",
                actor_id="admin-1",
            )

        # Gateway failure does not reverse ledger
        self.state.refund_mode = "decline"
        with self.assertRaises(PaymentProviderError):
            self.refund_service.refund_payment(
                payment_id=payment.id,
                amount_minor=2_000,
                reason="should decline",
                idempotency_key="rf-decline-1",
                actor_id="admin-1",
            )
        self.assertEqual(self.repo.get_account("acct-eur").balance_minor, 10_000)  # type: ignore[union-attr]

        # Partial refund 1: 4000
        self.state.refund_mode = "succeed"
        r1 = self.refund_service.refund_payment(
            payment_id=payment.id,
            amount_minor=4_000,
            reason="partial refund 1",
            idempotency_key="rf-idem-1",
            actor_id="admin-1",
        )
        self.assertEqual(r1.amount_minor, 4_000)
        self.assertEqual(self.repo.get_account("acct-eur").balance_minor, 6_000)  # type: ignore[union-attr]
        self.assertEqual(self.repo.get_payment_by_id(payment.id).status, "partially_refunded")  # type: ignore[union-attr]

        # Idempotent replay returns exact same RefundRecord without hitting gateway again
        calls_before_replay = len(self.state.refund_calls)
        r1_replay = self.refund_service.refund_payment(
            payment_id=payment.id,
            amount_minor=4_000,
            reason="partial refund 1",
            idempotency_key="rf-idem-1",
            actor_id="admin-1",
        )
        self.assertEqual(r1_replay.id, r1.id)
        self.assertEqual(len(self.state.refund_calls), calls_before_replay)
        self.assertEqual(self.repo.get_account("acct-eur").balance_minor, 6_000)  # type: ignore[union-attr]

        # Mismatched parameters with same idempotency key -> conflict
        with self.assertRaises(IdempotencyConflictError):
            self.refund_service.refund_payment(
                payment_id=payment.id,
                amount_minor=3_000,
                reason="partial refund 1",
                idempotency_key="rf-idem-1",
                actor_id="admin-1",
            )

        # Over-refund (7000 > remaining 6000) rejected
        with self.assertRaises(ProviderValidationError):
            self.refund_service.refund_payment(
                payment_id=payment.id,
                amount_minor=7_000,
                reason="too much",
                idempotency_key="rf-idem-over",
                actor_id="admin-1",
            )

        # Remaining full refund (amount_minor=None) -> 6000
        r2 = self.refund_service.refund_payment(
            payment_id=payment.id,
            amount_minor=None,
            reason="refund rest",
            idempotency_key="rf-idem-2",
            actor_id="admin-1",
        )
        self.assertEqual(r2.amount_minor, 6_000)
        self.assertEqual(self.repo.get_account("acct-eur").balance_minor, 0)  # type: ignore[union-attr]
        final_pay = self.repo.get_payment_by_id(payment.id)
        assert final_pay is not None
        self.assertEqual(final_pay.status, "refunded")
        self.assertEqual(final_pay.refunded_minor, 10_000)

        # Verify balanced double-entry ledger (sum DEBIT == sum CREDIT)
        debits = sum(e["amount_minor"] for e in self.repo.list_ledger_entries() if e["direction"] == "DEBIT")
        credits = sum(e["amount_minor"] for e in self.repo.list_ledger_entries() if e["direction"] == "CREDIT")
        self.assertEqual(debits, credits)

    def test_webhook_and_manual_disputes_freeze_funds_and_resolve_won_or_lost(self) -> None:
        p_won = self.repo.create_pending_payment(
            account_id="acct-eur",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-DISP-WON",
            amount_minor=8_000,
            currency="EUR",
            method="card",
            idempotency_key="idem-disp-won",
        )
        self.repo.apply_verified_topup_result(
            order_id="ORD-DISP-WON",
            gateway_transaction_id="PASREF-DW-1",
            result_status="success",
        )

        # Chargeback arrives via signed Global Payments webhook
        ts = format_gp_timestamp(self.now)
        msg = "Chargeback Dispute Raised"
        sig = compute_hpp_response_signature(
            timestamp=ts,
            merchant_id=self.config.merchant_id,
            order_id="ORD-DISP-WON",
            result="999",
            message=msg,
            pasref="DISP-WH-001",
            authcode="",
            shared_secret=self.config.shared_secret,
            algorithm="sha256",
        )
        outcome = self.webhook_service.process_status_update(
            payload={
                HPP_FIELDS.timestamp: ts,
                HPP_FIELDS.merchant_id: self.config.merchant_id,
                HPP_FIELDS.order_id: "ORD-DISP-WON",
                HPP_FIELDS.amount: "8000",
                HPP_FIELDS.currency: "EUR",
                HPP_FIELDS.result: "999",
                HPP_FIELDS.message: msg,
                HPP_FIELDS.pasref: "DISP-WH-001",
                HPP_FIELDS.authcode: "",
                HPP_FIELDS.signature_sha256: sig,
            },
            headers={},
        )
        self.assertEqual(outcome.status, "disputed")
        acct = self.repo.get_account("acct-eur")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 0)
        self.assertEqual(acct.frozen_minor, 8_000)

        flagged = self.refund_service.list_flagged_disputes()
        self.assertEqual(len(flagged), 1)
        self.assertEqual(flagged[0].source, "webhook")

        # Resolving WON unfreezes back to available balance and restores succeeded status
        resolved_won = self.refund_service.resolve_dispute(
            dispute_id=flagged[0].id,
            outcome="won",
            actor_id="admin-risk",
        )
        self.assertEqual(resolved_won.status, "won")
        self.assertFalse(resolved_won.flagged_for_admin)
        acct_after_win = self.repo.get_account("acct-eur")
        assert acct_after_win is not None
        self.assertEqual(acct_after_win.balance_minor, 8_000)
        self.assertEqual(acct_after_win.frozen_minor, 0)
        self.assertEqual(self.repo.get_payment_by_id(p_won.id).status, "succeeded")  # type: ignore[union-attr]

        # Manual admin dispute freeze -> resolve LOST
        manual = self.refund_service.open_manual_dispute(
            payment_id=p_won.id,
            amount_minor=5_000,
            reason="Manual issuer chargeback notice",
            actor_id="admin-ops",
        )
        self.assertTrue(manual.flagged_for_admin)
        self.assertEqual(self.repo.get_account("acct-eur").balance_minor, 3_000)  # type: ignore[union-attr]
        self.assertEqual(self.repo.get_account("acct-eur").frozen_minor, 5_000)  # type: ignore[union-attr]

        resolved_lost = self.refund_service.resolve_dispute(
            dispute_id=manual.id,
            outcome="lost",
            actor_id="admin-risk",
        )
        self.assertEqual(resolved_lost.status, "lost")
        acct_after_loss = self.repo.get_account("acct-eur")
        assert acct_after_loss is not None
        self.assertEqual(acct_after_loss.balance_minor, 3_000)
        self.assertEqual(acct_after_loss.frozen_minor, 0)

        # Ledger remains double-entry balanced across all settlement, dispute_hold, dispute_release, dispute_loss
        debits = sum(e["amount_minor"] for e in self.repo.list_ledger_entries() if e["direction"] == "DEBIT")
        credits = sum(e["amount_minor"] for e in self.repo.list_ledger_entries() if e["direction"] == "CREDIT")
        self.assertEqual(debits, credits)


if __name__ == "__main__":
    unittest.main()
