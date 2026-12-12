from __future__ import annotations

from app.core.config import Settings
from app.providers.base import PaymentProvider
from app.providers.globalpayments.provider import GlobalPaymentsProvider
from app.providers.stripe.provider import StripeProvider


def create_payment_provider(settings: Settings) -> PaymentProvider:
    """Drop-in factory selecting StripeProvider or GlobalPaymentsProvider via PAYMENT_PROVIDER."""
    name = settings.payment_provider.strip().lower()
    if name == "globalpayments":
        return GlobalPaymentsProvider(settings.globalpayments)
    if name == "stripe":
        return StripeProvider(settings.stripe)
    raise ValueError(f"Unsupported PAYMENT_PROVIDER: {settings.payment_provider}")
