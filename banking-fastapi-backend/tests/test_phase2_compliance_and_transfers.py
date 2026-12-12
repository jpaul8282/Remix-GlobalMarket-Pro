from __future__ import annotations

import time
import unittest
import uuid
from datetime import datetime, timedelta, timezone

from app.core.config import CurrencyMethodRule, GlobalPaymentsConfig, Settings, StripeConfig
from app.core.jwt_auth import create_supabase_jwt, verify_supabase_jwt
from app.core.security import InMemoryRateLimiter, StepUpRequiredError
from app.providers.base import ProviderValidationError
from app.services.compliance_service import ComplianceMonitoringService
from app.services.fx_service import FxConversionService
from app.services.ledger_service import LedgerService
from app.storage.compliance_repository import SqliteComplianceRepository
from app.storage.fx_repository import SqliteFxRepository
from app.storage.repository import SqliteBankingRepository

IBAN_A = "NL91ABNA0417164300"
IBAN_B = "NL20INGB0001234567"


class Phase2ComplianceAndIbanTransfersTests(unittest.TestCase):
    def setUp(self) -> None:
        self.jwt_secret = "phase2_test_supabase_jwt_secret_32_chars_min"
        self.decimals = {"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3}
        self.rules = {
            "EUR": CurrencyMethodRule(100, 5_000_000, ("card", "ideal"), ("card",)),
            "USD": CurrencyMethodRule(100, 5_000_000, ("card",), ("card",)),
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
                secret_key="sk_test_phase2_sandbox",
                webhook_secret="whsec_test_phase2_sandbox",
                minor_unit_decimals=self.decimals,
                currency_rules=self.rules,
            ),
            supabase_jwt_secret=self.jwt_secret,
            supabase_jwt_audience="authenticated",
        )
        self.banking_repo = SqliteBankingRepository(":memory:")
        self.fx_repo = SqliteFxRepository(self.banking_repo.conn)
        self.compliance_repo = SqliteComplianceRepository(self.banking_repo.conn)
        self.compliance_service = ComplianceMonitoringService(
            compliance_repository=self.compliance_repo,
            banking_repository=self.banking_repo,
            settings=self.settings,
        )
        self.rate_limiter = InMemoryRateLimiter(max_requests=500, window_seconds=60)
        self.fx_service = FxConversionService(
            banking_repository=self.banking_repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
            rate_limiter=self.rate_limiter,
            compliance_service=self.compliance_service,
        )
        self.ledger_service = LedgerService(
            banking_repository=self.banking_repo,
            fx_repository=self.fx_repo,
            settings=self.settings,
            rate_limiter=self.rate_limiter,
            compliance_service=self.compliance_service,
        )

        self.user_a = str(uuid.uuid4())
        self.user_b = str(uuid.uuid4())
        self.acc_a_id = str(uuid.uuid4())
        self.acc_b_id = str(uuid.uuid4())
        self.banking_repo.seed_account(
            account_id=self.acc_a_id,
            user_id=self.user_a,
            currency="EUR",
            balance_minor=2_000_000,
            iban=IBAN_A,
        )
        self.banking_repo.seed_account(
            account_id=self.acc_b_id,
            user_id=self.user_b,
            currency="EUR",
            balance_minor=0,
            iban=IBAN_B,
        )

    def _mfa_verified(self, user_id: str, *, mfa: bool) -> bool:
        now = int(time.time())
        token = create_supabase_jwt(
            user_id=user_id,
            jwt_secret=self.jwt_secret,
            mfa=mfa,
            now_epoch=now,
        )
        principal = verify_supabase_jwt(token, jwt_secret=self.jwt_secret, now_epoch=now)
        return principal.is_step_up_aal2

    def test_step_up_boundary_over_eur_500_with_iban_lookup(self) -> None:
        # 49_999 and 50_000 succeed without MFA
        for amount in (49_999, 50_000):
            tr = self.fx_service.execute_transfer(
                user_id=self.user_a,
                source_account_id=self.acc_a_id,
                to_iban=IBAN_B,
                source_amount_minor=amount,
                currency="EUR",
                idempotency_key=uuid.uuid4().hex,
                step_up_verified=self._mfa_verified(self.user_a, mfa=False),
            )
            self.assertEqual(tr.source_amount_minor, amount)
            self.assertEqual(tr.target_account_id, self.acc_b_id)

        # 50_001 (> EUR 500) must reject with step_up error when mfa=False
        with self.assertRaises(StepUpRequiredError) as ctx:
            self.fx_service.execute_transfer(
                user_id=self.user_a,
                source_account_id=self.acc_a_id,
                to_iban=IBAN_B,
                source_amount_minor=50_001,
                currency="EUR",
                idempotency_key=uuid.uuid4().hex,
                step_up_verified=self._mfa_verified(self.user_a, mfa=False),
            )
        self.assertIn("step_up", str(ctx.exception).lower())

        # Same 50_001 transfer succeeds once step-up MFA is present
        tr_ok = self.fx_service.execute_transfer(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            source_amount_minor=50_001,
            currency="EUR",
            idempotency_key=uuid.uuid4().hex,
            step_up_verified=self._mfa_verified(self.user_a, mfa=True),
        )
        self.assertEqual(tr_ok.source_amount_minor, 50_001)
        self.assertEqual(self.banking_repo.get_account(self.acc_b_id).balance_minor, 150_000)

    def test_unknown_iban_and_currency_mismatch_rejected(self) -> None:
        with self.assertRaises(ProviderValidationError):
            self.fx_service.execute_transfer(
                user_id=self.user_a,
                source_account_id=self.acc_a_id,
                to_iban="NL99UNKNOWN0000000000",
                source_amount_minor=1000,
                currency="EUR",
                idempotency_key=uuid.uuid4().hex,
                step_up_verified=False,
            )

        with self.assertRaises(ProviderValidationError):
            self.fx_service.execute_transfer(
                user_id=self.user_a,
                source_account_id=self.acc_a_id,
                to_iban=IBAN_B,
                source_amount_minor=1000,
                currency="USD",
                idempotency_key=uuid.uuid4().hex,
                step_up_verified=False,
            )

    def test_large_amount_flagged_and_threshold_boundary(self) -> None:
        # Exactly EUR 5,000.00 (500_000) does NOT trigger large_amount
        self.fx_service.execute_transfer(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            source_amount_minor=500_000,
            currency="EUR",
            idempotency_key=uuid.uuid4().hex,
            step_up_verified=self._mfa_verified(self.user_a, mfa=True),
        )
        self.assertFalse(
            any(f.rule == "large_amount" for f in self.compliance_service.list_flagged_transactions())
        )

        # EUR 5,000.01 (500_001) triggers large_amount and writes audit log
        idem = uuid.uuid4().hex
        tr = self.fx_service.execute_transfer(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            source_amount_minor=500_001,
            currency="EUR",
            idempotency_key=idem,
            step_up_verified=self._mfa_verified(self.user_a, mfa=True),
        )
        flagged = self.compliance_service.list_flagged_transactions()
        large_flags = [f for f in flagged if f.rule == "large_amount"]
        self.assertEqual(len(large_flags), 1)
        self.assertEqual(large_flags[0].transfer_id, tr.id)
        self.assertEqual(large_flags[0].severity, "high")

        # Idempotent retry does not create duplicate flagged_transactions row
        self.fx_service.execute_transfer(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            source_amount_minor=500_001,
            currency="EUR",
            idempotency_key=idem,
            step_up_verified=True,
        )
        self.assertEqual(
            len([f for f in self.compliance_service.list_flagged_transactions() if f.rule == "large_amount"]),
            1,
        )

    def test_velocity_rule_flags_sixth_transfer_within_window(self) -> None:
        t0 = datetime(2026, 12, 4, 10, 0, 0, tzinfo=timezone.utc)
        for i in range(5):
            self.fx_service.execute_transfer(
                user_id=self.user_a,
                source_account_id=self.acc_a_id,
                to_iban=IBAN_B,
                source_amount_minor=100,
                currency="EUR",
                idempotency_key=f"vel-{i}",
                step_up_verified=False,
                now=t0 + timedelta(seconds=i * 10),
            )
        self.assertFalse(
            any(f.rule == "velocity" for f in self.compliance_service.list_flagged_transactions())
        )

        # 6th transfer within 600s window triggers velocity flag
        sixth = self.fx_service.execute_transfer(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            source_amount_minor=100,
            currency="EUR",
            idempotency_key="vel-5",
            step_up_verified=False,
            now=t0 + timedelta(seconds=60),
        )
        vel_flags = [f for f in self.compliance_service.list_flagged_transactions() if f.rule == "velocity"]
        self.assertEqual(len(vel_flags), 1)
        self.assertEqual(vel_flags[0].transfer_id, sixth.id)
        self.assertEqual(vel_flags[0].details_json["recent_count"], 6)

        # LedgerService IBAN path also records compliance flags cleanly
        seventh = self.ledger_service.transfer_same_currency(
            user_id=self.user_a,
            source_account_id=self.acc_a_id,
            to_iban=IBAN_B,
            amount_minor=100,
            idempotency_key="vel-6-ledger",
            step_up_verified=False,
            now=t0 + timedelta(seconds=70),
        )
        vel_flags_after = [
            f for f in self.compliance_service.list_flagged_transactions() if f.rule == "velocity"
        ]
        self.assertEqual(len(vel_flags_after), 2)
        self.assertEqual(vel_flags_after[0].transfer_id, seventh.id)


if __name__ == "__main__":
    unittest.main()
