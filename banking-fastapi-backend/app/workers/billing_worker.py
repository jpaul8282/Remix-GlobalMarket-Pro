from __future__ import annotations

import logging
import os
from datetime import datetime, timezone
from typing import Any

from app.core.config import load_settings
from app.providers.factory import create_payment_provider
from app.services.billing_service import BillingEngineService, DailyBillingSummary
from app.storage.billing_repository import PostgresBillingRepository, SqliteBillingRepository
from app.storage.repository import PostgresBankingRepository, SqliteBankingRepository

logger = logging.getLogger(__name__)


def build_default_billing_service() -> BillingEngineService:
    settings = load_settings()
    if settings.database_url.startswith("postgresql"):
        banking_repo = PostgresBankingRepository(settings.database_url)
        billing_repo = PostgresBillingRepository(settings.database_url)
    else:
        banking_repo = SqliteBankingRepository(":memory:")
        billing_repo = SqliteBillingRepository(banking_repo.conn)

    provider = create_payment_provider(settings)
    return BillingEngineService(
        provider=provider,
        banking_repository=banking_repo,
        billing_repository=billing_repo,
        settings=settings,
    )


def run_daily_billing_sync(service: BillingEngineService | None = None) -> DailyBillingSummary:
    svc = service or build_default_billing_service()
    summary = svc.run_daily_billing(now=datetime.now(timezone.utc))
    logger.info(
        "Daily billing finished: due=%s renewed=%s requires_action=%s past_due=%s downgraded=%s canceled=%s errors=%s",
        summary.due_checked,
        summary.renewed,
        summary.requires_action,
        summary.retried_past_due,
        summary.downgraded,
        summary.canceled,
        summary.errors,
    )
    return summary


async def run_daily_billing_arq(ctx: dict[str, Any]) -> dict[str, int]:
    """ARQ async worker entrypoint for scheduled daily subscription billing."""
    svc = ctx.get("billing_service")
    summary = run_daily_billing_sync(svc)
    return summary.__dict__


class ArqWorkerSettings:
    """ARQ WorkerSettings with daily cron job (`arq app.workers.billing_worker.ArqWorkerSettings`)."""

    functions = [run_daily_billing_arq]
    redis_url = os.getenv("REDIS_URL", "redis://localhost:6379/0")

    @staticmethod
    def cron_jobs() -> list[Any]:
        from arq import cron  # type: ignore[import-not-found]

        return [cron(run_daily_billing_arq, hour=2, minute=0)]


def create_celery_app() -> Any:
    """Optional Celery app + beat schedule factory (`celery -A app.workers.billing_worker.celery_app worker -B`)."""
    from celery import Celery  # type: ignore[import-not-found]
    from celery.schedules import crontab  # type: ignore[import-not-found]

    broker_url = os.getenv("REDIS_URL", "redis://localhost:6379/0")
    celery = Celery("banking_billing_worker", broker=broker_url, backend=broker_url)
    celery.conf.beat_schedule = {
        "daily-subscription-billing": {
            "task": "app.workers.billing_worker.daily_billing_task",
            "schedule": crontab(hour=2, minute=0),
        }
    }

    @celery.task(name="app.workers.billing_worker.daily_billing_task")
    def daily_billing_task() -> dict[str, int]:
        return run_daily_billing_sync().__dict__

    return celery
