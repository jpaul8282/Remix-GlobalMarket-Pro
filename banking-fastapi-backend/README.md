# Banking Backend — Global Payments & Stripe Drop-In Integration

Drop-in `PaymentProvider` implementation (`GlobalPaymentsProvider` and `StripeProvider`) for the FastAPI + Supabase banking backend. Switching `PAYMENT_PROVIDER=globalpayments` or `PAYMENT_PROVIDER=stripe` preserves the ledger, API routes, and frontend checkout contract unchanged.

> **SANDBOX / TEST CREDENTIALS ONLY:** Never commit secrets or live merchant credentials. Configure all secrets exclusively via environment variables or a secret manager.

---

## 1. Module Overview

- **Provider Abstraction & Factory**:
  - `app/providers/base.py` — `PaymentProvider` interface and canonical events/results
  - `app/providers/factory.py` — `create_payment_provider(settings)`
  - `app/providers/globalpayments/mapping.py` — Isolated HPP & GP-API field mappings, status normalizers, zero/three-decimal minor-unit formatting
  - `app/providers/globalpayments/signature.py` — Realex/HPP `SHA256HASH` / `SHA1HASH` and GP-API `X-GP-Signature` verification (constant-time `hmac.compare_digest` + timestamp tolerance)
  - `app/providers/globalpayments/gateway_client.py` — HTTP client for status polling, refunds, and stored-token charges
  - `app/providers/globalpayments/provider.py` — `GlobalPaymentsProvider` (`hpp` and `hosted_fields` modes)
  - `app/providers/stripe/` — Drop-in `StripeProvider`
- **Services & Workers**:
  - `app/services/topup_service.py` — `POST /topups/checkout` with `Idempotency-Key`, rate limiting, and EUR 500 step-up 2FA
  - `app/services/webhook_service.py` — Verified status update handler (ledger credit inside single DB transaction), `gp_events` deduplication, dead-letter queue retries with exponential backoff, non-crediting customer return state
  - `app/services/reconciliation_service.py` — Settles/fails payments stuck `pending` > 15 minutes
  - `app/services/refund_dispute_service.py` — Full/partial idempotent refunds and chargeback/dispute freezes
  - `app/services/billing_service.py` & `app/services/invoice_pdf.py` — CIT tokenization, daily MIT renewals, 1/3/5 retry schedule + 7-day grace downgrade, 3DS `"authenticate payment"` link emails, VAT PDF invoices
  - `app/workers/billing_worker.py` — ARQ and Celery daily job entrypoints
  - `app/services/fx_service.py` — Zero/two/three-decimal multi-currency handling and explicit 30-second FX quotes
- **Database Migrations (Supabase / Postgres)**:
  - `supabase/migrations/0001_phase1_gp_core.sql` (`accounts`, `payments`, `ledger_entries`, `gp_events`, `gp_dead_letter_events`, `audit_logs`)
  - `supabase/migrations/0002_phase2_topup_idempotency.sql` (`api_idempotency_keys`, `payments.integration_style`)
  - `supabase/migrations/0003_phase3_refunds_disputes.sql` (`refunds`, `disputes`, `accounts.frozen_minor`)
  - `supabase/migrations/0004_phase4_billing_subscriptions.sql` (`plans`, `plan_prices`, `payment_methods`, `subscriptions`, `invoices`, `billing_notifications`)
  - `supabase/migrations/0005_phase5_fx_quotes.sql` (`fx_quotes`, `transfers`)

---

## 2. Sandbox Setup

1. **Copy environment template**:
   ```bash
   cp .env.example .env
   ```
   Fill in sandbox credentials only:
   - `PAYMENT_PROVIDER=globalpayments` (or `stripe`)
   - `GP_ENVIRONMENT=sandbox`
   - `GP_INTEGRATION_STYLE=hpp` (`hpp` or `hosted_fields`)
   - `GP_MERCHANT_ID`, `GP_ACCOUNT`, `GP_SHARED_SECRET` (HPP) or `GP_APP_ID`, `GP_APP_KEY` (GP-API)
   - `GP_RESPONSE_URL=https://<your-api-domain>/payments/globalpayments/response`
   - `GP_STATUS_URL=https://<your-api-domain>/webhooks/globalpayments`
   - `GP_BASE_URL=https://pay.sandbox.realexpayments.com/pay`
   - `GP_METHODS_CONFIG_PATH=config/gp_methods.json`

2. **Apply Supabase migrations in order (`0001` through `0005`)**:
   ```bash
   psql "$DATABASE_URL" -f supabase/migrations/0001_phase1_gp_core.sql
   psql "$DATABASE_URL" -f supabase/migrations/0002_phase2_topup_idempotency.sql
   psql "$DATABASE_URL" -f supabase/migrations/0003_phase3_refunds_disputes.sql
   psql "$DATABASE_URL" -f supabase/migrations/0004_phase4_billing_subscriptions.sql
   psql "$DATABASE_URL" -f supabase/migrations/0005_phase5_fx_quotes.sql
   ```

3. **Run API & Scheduled Workers**:
   ```bash
   uvicorn app.main:app --reload
   # Celery daily scheduler:
   celery -A app.workers.billing_worker.celery_app worker -B
   # Or ARQ worker:
   arq app.workers.billing_worker.ArqWorkerSettings
   ```

4. **Run Unit, Integration & Cross-Provider Contract Tests**:
   ```bash
   PYTHONPATH=. python3 -m unittest discover -s tests -t . -v
   ```

---

## 3. Gateway Field Verification Checklist (Verify Against Your GP Account Docs)

All field keys are isolated in `app/providers/globalpayments/mapping.py` (`HppFieldNames` and `GpApiFieldNames`). Verify each row against your Global Payments Merchant Portal documentation before sandbox certification:

- [ ] **HPP Endpoint URL (`GP_BASE_URL`)**: Confirm `https://pay.sandbox.realexpayments.com/pay` vs regional sandbox/HPP v2 endpoint.
- [ ] **Signature Algorithm (`GP_SIGNATURE_ALGORITHM`)**: Confirm whether your sub-account expects `SHA256HASH` (`sha256`, default) or legacy `SHA1HASH` (`sha1`).
- [ ] **Outbound Request Fields (`HppFieldNames`)**:
  - `MERCHANT_ID`, `ACCOUNT`, `ORDER_ID`, `AMOUNT`, `CURRENCY`, `TIMESTAMP`
  - `AUTO_SETTLE_FLAG`, `HPP_VERSION` (`2`), `HPP_LANG`
  - `MERCHANT_RESPONSE_URL` (browser return) and `HPP_TX_STATUS_URL` (server-to-server Status Update URL)
  - `PM_METHODS` values (`cards`, `ideal`, `applepay`, `googlepay`) — verify exact APM string codes enabled on your merchant sub-account
- [ ] **Card Storage & Stored Credential Flags (`HppFieldNames`)**:
  - `CARD_STORAGE_ENABLE`, `OFFER_SAVE_CARD`, `PAYER_EXIST`, `PAYER_REF`, `PMT_REF`
  - `HPP_CHALLENGE_REQUEST_INDICATOR`, `HPP_STORED_CREDENTIAL_TYPE`, `HPP_STORED_CREDENTIAL_INITIATOR`, `HPP_STORED_CREDENTIAL_SEQUENCE`
- [ ] **Inbound Response & Status Update Fields (`HppFieldNames`)**:
  - `RESULT` (`00` success), `MESSAGE`, `PASREF`, `AUTHCODE`, `BATCHID`
  - Tokenization return fields: `SAVED_PMT_REF`, `SAVED_PAYER_REF`, `SAVED_PMT_TYPE`, `SAVED_PMT_DIGITS`, `SAVED_PMT_EXPDATE`
- [ ] **GP-API Hosted Fields (`GpApiFieldNames`, if switching `GP_INTEGRATION_STYLE=hosted_fields`)**:
  - `X-GP-Signature`, `X-GP-Idempotency`, `X-GP-Version` (`2021-03-22`)
  - Body keys `id`, `reference`, `status`, `amount`, `currency`, `time_created`, `action.result_code`

---

## 4. iDEAL & Recurring-Payment Enablement Checklist

- [ ] **One-Time iDEAL (`EUR`)**: Confirm iDEAL is active on `GP_ACCOUNT` in Global Payments Portal and present in `config/gp_methods.json` under `currencies.EUR.enabled_methods`.
- [ ] **Recurring Feature Flag (`GP_IDEAL_RECURRING=false`)**: Leave `GP_IDEAL_RECURRING=false` unless your contract explicitly supports iDEAL SEPA/recurring mandates; otherwise recurring renewals require a stored card token (`card`).
- [ ] **Explicit Customer Consent**: Verify UI requires unchecked opt-in consent (`save_payment_method=true` / `consent_given=true`) before sending `CARD_STORAGE_ENABLE=1`.
- [ ] **CIT vs MIT Tagging**: Verify initial checkout tags `HPP_STORED_CREDENTIAL_INITIATOR=cardholder` + `sequence=first`, and daily renewals send `initiator=merchant` + `stored_credential_reason=recurring`.
- [ ] **3-D Secure / SCA Recovery**: Confirm email delivery works for `sca_authentication_required` notifications containing `/billing/authenticate/{token}` so `requires_action` subscriptions recover cleanly via customer-initiated authentication.
- [ ] **No PAN Storage**: Verify `payment_methods` only stores gateway `token`, `brand`, `last4`, and `exp_mmyy` — never raw card numbers or CVV.

---

## 5. Production Go-Live Checklist

- [ ] **Secrets & Key Rotation**:
  - Store `GP_SHARED_SECRET`, `GP_APP_KEY`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, and `SUPABASE_SERVICE_ROLE_KEY` in Cloud Secret Manager (never `.env` in git).
  - Switch `GP_ENVIRONMENT=production` and update `GP_BASE_URL` / `GP_GPAPI_BASE_URL` to Global Payments production endpoints.
- [ ] **URL & IP Allowlisting**:
  - Register production `GP_RESPONSE_URL` and `GP_STATUS_URL` in the Global Payments Merchant Portal (HTTPS/TLS 1.2+ only).
  - Populate `GP_WEBHOOK_ALLOWED_IPS` (comma-separated CIDRs published by Global Payments) and ensure `X-Forwarded-For` is set exclusively by your trusted reverse proxy/load balancer.
- [ ] **PCI SAQ-A Boundary**:
  - Confirm cardholder data only touches Global Payments HPP or Hosted Fields iframes; confirm log redaction middleware masks hashes, secrets, tokens, emails, and card digits.
- [ ] **Security Controls**:
  - Verify API rate limiting is backed by Redis in multi-instance deployments (replacing `InMemoryRateLimiter`).
  - Verify step-up 2FA enforcement above EUR 500 (`GP_STEP_UP_2FA_THRESHOLD_EUR_MINOR=50000`) on top-ups and cross-currency transfers.
- [ ] **Settlement, Reconciliation & Alerting**:
  - Schedule `reconcile_stale_payments` every 5–10 minutes (`> 15 min` pending threshold) and `retry_due_dead_letters` every 5 minutes.
  - Monitor `gp_dead_letter_events` unresolved rows, unresolved `disputes` (chargebacks), daily settlement file totals vs `ledger_entries`, and `audit_logs`.
