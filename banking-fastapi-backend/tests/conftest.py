from __future__ import annotations

import uuid
from dataclasses import dataclass

from app.core.jwt_auth import create_supabase_jwt

IBAN_A = "NL91ABNA0417164300"
IBAN_B = "NL20INGB0001234567"


@dataclass(frozen=True)
class _TestUser:
    id: str
    email: str


@dataclass(frozen=True)
class _TestAccount:
    id: str
    user_id: str
    iban: str | None
    currency: str
    balance_minor: int


try:
    import pytest
    import pytest_asyncio  # type: ignore[import-not-found]
    from httpx import ASGITransport, AsyncClient  # type: ignore[import-not-found]
except ImportError:  # pragma: no cover - stdlib-only unittest environment without pytest/httpx
    pytest = None  # type: ignore[assignment]
    pytest_asyncio = None  # type: ignore[assignment]
    ASGITransport = None  # type: ignore[assignment]
    AsyncClient = None  # type: ignore[assignment]


if pytest is not None and AsyncClient is not None:

    @pytest.fixture()
    def app_instance(monkeypatch):
        monkeypatch.setenv("SUPABASE_JWT_SECRET", "phase2_pytest_supabase_jwt_secret_32ch")
        monkeypatch.setenv("PAYMENT_PROVIDER", "stripe")
        monkeypatch.setenv("STRIPE_SECRET_KEY", "sk_test_sandbox")
        monkeypatch.setenv("STRIPE_WEBHOOK_SECRET", "whsec_test_sandbox")
        monkeypatch.setenv("STEP_UP_2FA_THRESHOLD_EUR_MINOR", "50000")
        from app.main import create_app

        return create_app()

    @pytest_asyncio.fixture()
    async def client(app_instance):
        transport = ASGITransport(app=app_instance)
        async with AsyncClient(transport=transport, base_url="http://testserver") as async_client:
            yield async_client

    @pytest.fixture()
    def user_factory(app_instance):
        async def _create_user(
            *,
            iban: str | None = None,
            balance_minor: int = 0,
            currency: str = "EUR",
        ) -> tuple[_TestUser, _TestAccount]:
            user_id = str(uuid.uuid4())
            account_id = str(uuid.uuid4())
            assigned_iban = iban or f"NL{uuid.uuid4().int % 90 + 10}BANK{uuid.uuid4().int % 10**10:010d}"
            app_instance.state.repository.seed_account(
                account_id=account_id,
                user_id=user_id,
                currency=currency,
                balance_minor=balance_minor,
                iban=assigned_iban,
            )
            acct = app_instance.state.repository.get_account(account_id)
            assert acct is not None
            user = _TestUser(id=user_id, email=f"{user_id[:8]}@example.test")
            return user, _TestAccount(
                id=acct.id,
                user_id=acct.user_id,
                iban=acct.iban,
                currency=acct.currency,
                balance_minor=acct.balance_minor,
            )

        return _create_user

    @pytest.fixture()
    def auth_headers(app_instance):
        secret = app_instance.state.settings.supabase_jwt_secret

        def _headers(user: _TestUser, *, mfa: bool = False) -> dict[str, str]:
            token = create_supabase_jwt(
                user_id=user.id,
                jwt_secret=secret,
                email=user.email,
                mfa=mfa,
                aal="aal2" if mfa else "aal1",
            )
            return {"Authorization": f"Bearer {token}"}

        return _headers
