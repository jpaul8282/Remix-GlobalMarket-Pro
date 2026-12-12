# GlobalMarket Pro Payment Simulation — Phase 4 Recurring Billing & Tokenization

## 1. Architecture Overview

Phase 4 exposes and secures the recurring-billing engine under Supabase JWT authentication and drop-in provider selection (`stripe` or `globalpayments`):

1. **Plan Catalog & Self-Serve Subscription Checkout (`GET /billing/plans`, `POST /billing/subscribe`)**
   - Lists active subscription tiers (`plans` + `plan_prices` in minor units + `vat_bps`).
   - `POST /billing/subscribe` requires explicit `consent_given=true`, gates `ideal` recurring behind `GP_IDEAL_RECURRING=true`, creates an initial invoice (`requires_action` subscription), and starts a Customer-Initiated (CIT) checkout session with `save_payment_method=true`.
   - Verified webhook confirmation marks the invoice `paid`, saves the gateway token (brand, last4, expiry only — zero PAN stored), binds `payment_method_id`, and activates the billing period.
2. **Customer Portal & Token Lifecycle (`GET /billing`, `POST /subscriptions/cancel`, `POST /billing/payment-method`, `DELETE /billing/payment-method/{id}`, `GET /invoices`, `GET /invoices/{id}/pdf`)**
   - All customer billing routes enforce `get_current_principal` (Supabase HS256 JWT verification when `SUPABASE_JWT_SECRET` is configured).
   - App-generated VAT invoice PDFs use the authenticated principal's email and minor-unit precision table.
   - `POST /admin/billing/run-daily` enforces `require_admin_actor` (`admin`/`service_role` claims in production).
3. **Drop-In Scheduled Workers (`app/workers/billing_worker.py`)**
   - `build_default_billing_service()` uses `create_payment_provider(settings)` so ARQ (`run_daily_billing_arq`) and Celery (`daily_billing_task`) honor `PAYMENT_PROVIDER=stripe|globalpayments` identically.

---

## 2. Phase 4 Scenario Test Matrix

| ID | Category | Scenario | Expected Result | Automated Test |
|---|---|---|---|---|
| P4-01 | Catalog / Consent | Fetch `list_plans` and attempt `start_subscription_checkout` with `consent_given=False` or `method="ideal"` (`GP_IDEAL_RECURRING=false`) | Plans listed with VAT pricing; unconsented or disabled iDEAL mandate rejected (`ProviderValidationError`) | `test_subscription_checkout_consent_and_webhook_activation_with_stripe` |
| P4-02 | CIT -> Webhook | Initiate subscription checkout -> verified Stripe `checkout.session.completed` webhook arrives | Card token stored (no PAN), `payment_method_id` linked, subscription activated, invoice marked `paid`, VAT PDF renders real customer email | `test_subscription_checkout_consent_and_webhook_activation_with_stripe` |
| P4-03 | Token Lifecycle | Customer revokes saved payment method (`revoke_payment_method`), then retries revocation or cross-user revocation | Method marked `revoked`, `is_default=False`, subscription link cleared, audit log recorded; cross-user lookup rejected | `test_payment_method_revocation_and_ownership_enforcement` |
| P4-04 | Drop-In Worker | `billing_worker.build_default_billing_service()` initialized under `PAYMENT_PROVIDER=stripe` and `PAYMENT_PROVIDER=globalpayments` | Factory instantiates matching provider and `run_daily_billing_sync` completes cleanly | `test_billing_worker_uses_configured_payment_provider` |
