from __future__ import annotations

import json
import unittest
from datetime import datetime, timedelta, timezone

from app.core.config import GlobalPaymentsConfig
from app.core.redaction import REDACTED_MARKER, redact_headers, redact_payload
from app.providers.base import SignatureVerificationError
from app.providers.globalpayments.ip_allowlist import is_ip_allowed
from app.providers.globalpayments.mapping import HPP_FIELDS
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.globalpayments.signature import (
    compute_gpapi_webhook_signature,
    compute_hpp_request_signature,
    compute_hpp_response_signature,
    format_gp_timestamp,
    verify_gpapi_webhook_signature,
    verify_hpp_callback_signature,
)
from app.services.webhook_service import (
    GlobalPaymentsWebhookService,
    WebhookForbiddenError,
    WebhookMismatchError,
)
from app.storage.repository import SqliteBankingRepository


class Phase1SignatureAndWebhookTests(unittest.TestCase):
    def setUp(self) -> None:
        self.now = datetime(2026, 12, 3, 18, 0, 0, tzinfo=timezone.utc)
        self.ts = format_gp_timestamp(self.now)
        self.config = GlobalPaymentsConfig(
            environment="sandbox",
            integration_style="hpp",
            merchant_id="sandbox_merchant_id",
            account="internet",
            shared_secret="sandbox_shared_secret_unit_test",
            app_id="sandbox_app_id",
            app_key="sandbox_app_key_unit_test",
            signature_algorithm="sha256",
            timestamp_tolerance_seconds=300,
            webhook_allowed_ips=("10.20.30.0/24", "192.168.1.50"),
            minor_unit_decimals={"EUR": 2, "USD": 2, "JPY": 0, "KWD": 3},
        )
        self.repo = SqliteBankingRepository(":memory:")
        self.repo.seed_account(
            account_id="acct-eur-1",
            user_id="user-1",
            currency="EUR",
            balance_minor=10_000,
        )
        self.repo.create_pending_payment(
            account_id="acct-eur-1",
            user_id="user-1",
            provider="globalpayments",
            order_id="ORD-1001",
            amount_minor=25_000,
            currency="EUR",
            method="ideal",
            idempotency_key="idem-ord-1001",
        )
        self.provider = GlobalPaymentsProvider(self.config, clock=lambda: self.now)
        self.service = GlobalPaymentsWebhookService(
            provider=self.provider,
            repository=self.repo,
            config=self.config,
        )

    def _signed_hpp_callback(
        self,
        *,
        order_id: str = "ORD-1001",
        amount: str = "25000",
        currency: str = "EUR",
        result: str = "00",
        message: str = "[ test system ] Authorised",
        pasref: str = "1733248800123456",
        authcode: str = "123456",
        timestamp: str | None = None,
        secret: str | None = None,
    ) -> dict[str, str]:
        ts = timestamp or self.ts
        sig = compute_hpp_response_signature(
            timestamp=ts,
            merchant_id=self.config.merchant_id,
            order_id=order_id,
            result=result,
            message=message,
            pasref=pasref,
            authcode=authcode,
            shared_secret=secret or self.config.shared_secret,
            algorithm="sha256",
        )
        return {
            HPP_FIELDS.timestamp: ts,
            HPP_FIELDS.merchant_id: self.config.merchant_id,
            HPP_FIELDS.order_id: order_id,
            HPP_FIELDS.amount: amount,
            HPP_FIELDS.currency: currency,
            HPP_FIELDS.result: result,
            HPP_FIELDS.message: message,
            HPP_FIELDS.pasref: pasref,
            HPP_FIELDS.authcode: authcode,
            HPP_FIELDS.signature_sha256: sig,
        }

    def test_hpp_request_and_response_signatures_verify_and_reject_tampering(self) -> None:
        req_sig = compute_hpp_request_signature(
            timestamp=self.ts,
            merchant_id=self.config.merchant_id,
            order_id="ORD-1001",
            amount="25000",
            currency="EUR",
            shared_secret=self.config.shared_secret,
            algorithm="sha256",
        )
        self.assertEqual(len(req_sig), 64)

        payload = self._signed_hpp_callback()
        alg = verify_hpp_callback_signature(
            payload,
            shared_secret=self.config.shared_secret,
            expected_merchant_id=self.config.merchant_id,
            algorithm="sha256",
            tolerance_seconds=300,
            now=self.now,
        )
        self.assertEqual(alg, "sha256")

        # Tamper result / pasref / signature
        tampered = dict(payload)
        tampered[HPP_FIELDS.result] = "101"
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                tampered,
                shared_secret=self.config.shared_secret,
                expected_merchant_id=self.config.merchant_id,
                algorithm="sha256",
                now=self.now,
            )

        # Wrong secret
        wrong_secret = self._signed_hpp_callback(secret="wrong_secret")
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                wrong_secret,
                shared_secret=self.config.shared_secret,
                expected_merchant_id=self.config.merchant_id,
                now=self.now,
            )

        # Missing signature
        unsigned = dict(payload)
        del unsigned[HPP_FIELDS.signature_sha256]
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                unsigned,
                shared_secret=self.config.shared_secret,
                expected_merchant_id=self.config.merchant_id,
                now=self.now,
            )

    def test_timestamp_window_rejects_expired_and_future_timestamps(self) -> None:
        stale_ts = format_gp_timestamp(self.now - timedelta(seconds=301))
        stale_payload = self._signed_hpp_callback(timestamp=stale_ts)
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                stale_payload,
                shared_secret=self.config.shared_secret,
                expected_merchant_id=self.config.merchant_id,
                tolerance_seconds=300,
                now=self.now,
            )

        future_ts = format_gp_timestamp(self.now + timedelta(seconds=301))
        future_payload = self._signed_hpp_callback(timestamp=future_ts)
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                future_payload,
                shared_secret=self.config.shared_secret,
                expected_merchant_id=self.config.merchant_id,
                tolerance_seconds=300,
                now=self.now,
            )

        bad_format = self._signed_hpp_callback(timestamp="not-a-timestamp")
        with self.assertRaises(SignatureVerificationError):
            verify_hpp_callback_signature(
                bad_format,
                shared_secret=self.config.shared_secret,
                now=self.now,
            )

    def test_gpapi_hmac_signature_verification(self) -> None:
        body = json.dumps({"id": "TRN_123", "reference": "ORD-1001", "status": "CAPTURED"}).encode("utf-8")
        sig = compute_gpapi_webhook_signature(body, self.config.app_key)
        verify_gpapi_webhook_signature(
            raw_body=body,
            headers={"X-GP-Signature": sig},
            app_key=self.config.app_key,
        )
        with self.assertRaises(SignatureVerificationError):
            verify_gpapi_webhook_signature(
                raw_body=body + b" ",
                headers={"X-GP-Signature": sig},
                app_key=self.config.app_key,
            )

    def test_ip_allowlist_and_redaction(self) -> None:
        self.assertTrue(is_ip_allowed("10.20.30.42", self.config.webhook_allowed_ips))
        self.assertTrue(is_ip_allowed("192.168.1.50", self.config.webhook_allowed_ips))
        self.assertFalse(is_ip_allowed("203.0.113.9", self.config.webhook_allowed_ips))
        self.assertTrue(is_ip_allowed("203.0.113.9", ()))

        redacted = redact_payload(
            {
                "ORDER_ID": "ORD-1001",
                "RESULT": "00",
                "SHA256HASH": "abcdef123456",
                "SAVED_PMT_REF": "pmt_secret_token",
                "SAVED_PMT_DIGITS": "424242xxxxxx4242",
                "HPP_CUSTOMER_EMAIL": "alice@example.com",
            }
        )
        self.assertEqual(redacted["ORDER_ID"], "ORD-1001")
        self.assertEqual(redacted["SHA256HASH"], REDACTED_MARKER)
        self.assertEqual(redacted["SAVED_PMT_REF"], REDACTED_MARKER)
        self.assertEqual(redacted["HPP_CUSTOMER_EMAIL"], REDACTED_MARKER)
        self.assertEqual(redacted["SAVED_PMT_DIGITS"], "***4242")

        headers = redact_headers({"Content-Type": "application/json", "X-GP-Signature": "deadbeef"})
        self.assertEqual(headers["Content-Type"], "application/json")
        self.assertEqual(headers["X-GP-Signature"], REDACTED_MARKER)

    def test_verified_status_update_credits_ledger_once_and_ignores_duplicates(self) -> None:
        payload = self._signed_hpp_callback()

        # Non-allowlisted IP is blocked before any ledger change
        with self.assertRaises(WebhookForbiddenError):
            self.service.process_status_update(
                payload=payload,
                headers={},
                client_ip="198.51.100.77",
            )

        # Valid status update settles payment + credits balance + records balanced double-entry
        outcome1 = self.service.process_status_update(
            payload=payload,
            headers={},
            client_ip="10.20.30.15",
        )
        self.assertEqual(outcome1.status, "settled")

        acct = self.repo.get_account("acct-eur-1")
        self.assertIsNotNone(acct)
        assert acct is not None
        self.assertEqual(acct.balance_minor, 35_000)

        payment = self.repo.get_payment_by_order_id("ORD-1001")
        assert payment is not None
        self.assertEqual(payment.status, "succeeded")
        self.assertEqual(payment.gateway_transaction_id, "1733248800123456")

        ledger = self.repo.list_ledger_entries()
        self.assertEqual(len(ledger), 2)
        debits = sum(e["amount_minor"] for e in ledger if e["direction"] == "DEBIT")
        credits = sum(e["amount_minor"] for e in ledger if e["direction"] == "CREDIT")
        self.assertEqual(debits, 25_000)
        self.assertEqual(credits, 25_000)

        # Replay of exact same status update -> duplicate_ignored, no double credit
        outcome2 = self.service.process_status_update(
            payload=payload,
            headers={},
            client_ip="10.20.30.15",
        )
        self.assertEqual(outcome2.status, "duplicate_ignored")
        acct_after = self.repo.get_account("acct-eur-1")
        assert acct_after is not None
        self.assertEqual(acct_after.balance_minor, 35_000)

    def test_status_update_rejects_amount_and_currency_mismatch(self) -> None:
        tampered_amount = self._signed_hpp_callback(amount="99999")
        with self.assertRaises(WebhookMismatchError):
            self.service.process_status_update(
                payload=tampered_amount,
                headers={},
                client_ip="10.20.30.15",
            )

        tampered_currency = self._signed_hpp_callback(currency="USD")
        with self.assertRaises(WebhookMismatchError):
            self.service.process_status_update(
                payload=tampered_currency,
                headers={},
                client_ip="10.20.30.15",
            )

        # Account balance must remain untouched
        acct = self.repo.get_account("acct-eur-1")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 10_000)

    def test_customer_return_verifies_signature_and_never_credits_account(self) -> None:
        payload = self._signed_hpp_callback()
        ret = self.service.process_customer_return(payload=payload)
        self.assertEqual(ret.ui_state, "processing")
        self.assertEqual(ret.order_id, "ORD-1001")

        # Balance MUST NOT be credited on customer return alone
        acct = self.repo.get_account("acct-eur-1")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 10_000)
        payment = self.repo.get_payment_by_order_id("ORD-1001")
        assert payment is not None
        self.assertEqual(payment.status, "pending")

    def test_dead_letter_queue_and_exponential_backoff(self) -> None:
        dlq = self.repo.enqueue_dead_letter(
            event_key="gp:status_update:ORD-1001:tx1:00:ts1",
            channel="status_update",
            payload_redacted={
                "ORDER_ID": "ORD-1001",
                "PASREF": "tx_dlq_1",
                "RESULT": "00",
            },
            error_message="Transient DB lock timeout",
            max_retries=3,
        )
        self.assertEqual(dlq.status, "pending_retry")

        # Simulate first failed retry -> next_retry_at moves forward by 120s (60 * 2^1)
        t0 = datetime(2026, 12, 3, 18, 5, 0, tzinfo=timezone.utc)
        after_fail = self.repo.mark_dead_letter_retry(dlq.id, resolved=False, error_message="Still down", now=t0)
        self.assertEqual(after_fail.retry_count, 1)
        self.assertEqual(after_fail.next_retry_at, t0 + timedelta(seconds=120))

        # Backdate next_retry_at in SQLite so worker picks it up and resolves settlement
        self.repo.conn.execute(
            "UPDATE gp_dead_letter_events SET next_retry_at = ? WHERE id = ?",
            ((datetime.now(timezone.utc) - timedelta(seconds=5)).isoformat(), dlq.id),
        )
        self.repo.conn.commit()

        resolved = self.service.retry_due_dead_letters()
        self.assertEqual(resolved, 1)
        acct = self.repo.get_account("acct-eur-1")
        assert acct is not None
        self.assertEqual(acct.balance_minor, 35_000)


if __name__ == "__main__":
    unittest.main()
