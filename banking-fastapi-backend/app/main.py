from __future__ import annotations

from typing import Any

from fastapi import FastAPI, Request, Response

from app.api.routes.admin_payments import router as admin_payments_router
from app.api.routes.billing import router as billing_router
from app.api.routes.fx import router as fx_router
from app.api.routes.ledger import router as ledger_router
from app.api.routes.topups import router as topups_router
from app.api.routes.webhooks import router as webhooks_router
from app.core.config import load_settings
from app.core.security import InMemoryRateLimiter
from app.providers.factory import create_payment_provider
from app.services.billing_service import BillingEngineService
from app.services.compliance_service import ComplianceMonitoringService
from app.services.fx_service import FxConversionService
from app.services.ledger_service import LedgerService
from app.services.reconciliation_service import ReconciliationService
from app.services.refund_dispute_service import RefundAndDisputeService
from app.services.topup_service import TopupCheckoutService
from app.services.webhook_service import GlobalPaymentsWebhookService
from app.storage.billing_repository import PostgresBillingRepository, SqliteBillingRepository
from app.storage.compliance_repository import PostgresComplianceRepository, SqliteComplianceRepository
from app.storage.fx_repository import PostgresFxRepository, SqliteFxRepository
from app.storage.repository import PostgresBankingRepository, SqliteBankingRepository


def create_app() -> FastAPI:
    settings = load_settings()
    app = FastAPI(title="GlobalMarket Banking API", version="0.1.0")

    if settings.database_url.startswith("postgresql"):
        repo = PostgresBankingRepository(settings.database_url)
        billing_repo = PostgresBillingRepository(settings.database_url)
        fx_repo = PostgresFxRepository(settings.database_url)
        compliance_repo = PostgresComplianceRepository(settings.database_url)
    else:
        repo = SqliteBankingRepository(":memory:")
        billing_repo = SqliteBillingRepository(repo.conn)
        fx_repo = SqliteFxRepository(repo.conn)
        compliance_repo = SqliteComplianceRepository(repo.conn)

    provider = create_payment_provider(settings)
    allowed_ips = (
        settings.stripe.webhook_allowed_ips
        if provider.name == "stripe"
        else settings.globalpayments.webhook_allowed_ips
    )
    rate_limiter = InMemoryRateLimiter(max_requests=20, window_seconds=60)
    compliance_service = ComplianceMonitoringService(
        compliance_repository=compliance_repo,
        banking_repository=repo,
        settings=settings,
    )
    webhook_service = GlobalPaymentsWebhookService(
        provider=provider,
        repository=repo,
        config=settings.globalpayments,
        billing_repository=billing_repo,
        allowed_ips=allowed_ips,
        compliance_service=compliance_service,
    )
    app.state.settings = settings
    app.state.repository = repo
    app.state.billing_repository = billing_repo
    app.state.fx_repository = fx_repo
    app.state.payment_provider = provider
    app.state.gp_provider = provider
    app.state.webhook_service = webhook_service
    app.state.gp_webhook_service = webhook_service
    app.state.topup_service = TopupCheckoutService(
        provider=provider,
        repository=repo,
        settings=settings,
        rate_limiter=rate_limiter,
    )
    app.state.reconciliation_service = ReconciliationService(
        provider=provider,
        repository=repo,
    )
    app.state.refund_dispute_service = RefundAndDisputeService(
        provider=provider,
        repository=repo,
    )
    app.state.billing_service = BillingEngineService(
        provider=provider,
        banking_repository=repo,
        billing_repository=billing_repo,
        settings=settings,
    )
    app.state.compliance_repository = compliance_repo
    app.state.compliance_service = compliance_service
    app.state.fx_service = FxConversionService(
        banking_repository=repo,
        fx_repository=fx_repo,
        settings=settings,
        rate_limiter=rate_limiter,
        compliance_service=compliance_service,
    )
    app.state.ledger_service = LedgerService(
        banking_repository=repo,
        fx_repository=fx_repo,
        settings=settings,
        rate_limiter=rate_limiter,
        compliance_service=compliance_service,
    )

    app.include_router(ledger_router)
    app.include_router(topups_router)
    app.include_router(webhooks_router)
    app.include_router(admin_payments_router)
    app.include_router(billing_router)
    app.include_router(fx_router)

    @app.middleware("http")
    async def add_security_headers(request: Request, call_next: Any) -> Response:
        response = await call_next(request)
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("X-Frame-Options", "DENY")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        response.headers.setdefault("Cache-Control", "no-store")
        return response

    @app.get("/health")
    def health() -> dict[str, str]:
        return {
            "status": "ok",
            "payment_provider": settings.payment_provider,
            "gp_environment": settings.globalpayments.environment,
        }

    return app


app = create_app()
