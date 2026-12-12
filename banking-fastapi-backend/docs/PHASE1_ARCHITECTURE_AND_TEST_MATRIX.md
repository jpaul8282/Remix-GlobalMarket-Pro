# GlobalMarket Pro Payment Simulation — Phase 1 Architecture, ERD & Test Matrix

## 1. Architecture Overview

Phase 1 establishes the financial core on **FastAPI + Supabase PostgreSQL** with **Stripe (test mode)** as the initial `PaymentProvider` implementation:

1. **Auth & Edge Layer (`app/core/jwt_auth.py`, `app/core/security.py`, `app/api/routes/`)**
   - Verifies Supabase Auth HS256 Bearer JWTs (`SUPABASE_JWT_SECRET`, `aud=authenticated`, `exp`/`nbf`, `sub` -> `user_id`, `aal=aal2` for step-up 2FA).
   - Sliding-window rate limiting and EUR 500 (`50_000` minor units) step-up 2FA enforcement.
2. **Domain Services (`app/services/ledger_service.py`, `app/services/topup_service.py`, `app/services/webhook_service.py`)**
   - Strictly integer minor-unit math (`BIGINT` cents/minor units; zero floats).
   - Double-entry ledger invariants: every balanced `journal_id` enforces `SUM(CREDIT) == SUM(DEBIT)` per currency.
   - `Idempotency-Key` enforcement returning cached results on exact retry and HTTP `409` on parameter conflict.
3. **Provider Abstraction (`app/providers/base.py`, `app/providers/factory.py`, `app/providers/stripe/`)**
   - `PaymentProvider` interface selected by `PAYMENT_PROVIDER=stripe` (first provider, test mode `sk_test_...`) and interchangeable with `globalpayments`.
4. **Persistence & Row Locking (`app/storage/repository.py`, `app/storage/fx_repository.py`, `supabase/migrations/`)**
   - Supabase PostgreSQL migrations (`0001`–`0006`) with Row-Level Security (`ENABLE ROW LEVEL SECURITY`), owner-scoped `SELECT` policies (`auth.uid() = user_id`), client-side write lockdown (`service_role` only), append-only `ledger_entries` and `audit_logs` triggers, and canonical sorted `SELECT ... FOR UPDATE` row locking (`ORDER BY id`) to prevent bidirectional transfer deadlocks.

---

## 2. Entity-Relationship Diagram (ERD)

```mermaid
erDiagram
    ACCOUNTS ||--o{ LEDGER_ENTRIES : "account_id (nullable for system_account)"
    ACCOUNTS ||--o{ TRANSFERS : "source_account_id / target_account_id"
    ACCOUNTS ||--o{ PAYMENTS : "account_id"
    FX_QUOTES ||--o{ TRANSFERS : "fx_quote_id"
    PAYMENTS ||--o{ REFUNDS : "payment_id"
    PAYMENTS ||--o{ DISPUTES : "payment_id"

    ACCOUNTS {
        uuid id PK
        uuid user_id
        char3 currency
        bigint balance_minor
        bigint frozen_minor
        text status
    }

    LEDGER_ENTRIES {
        uuid id PK
        uuid journal_id
        uuid account_id FK
        text system_account
        text direction "DEBIT | CREDIT"
        bigint amount_minor
        char3 currency
        text reference_type
        text reference_id
    }

    TRANSFERS {
        uuid id PK
        uuid user_id
        uuid source_account_id FK
        uuid target_account_id FK
        char3 source_currency
        char3 target_currency
        bigint source_amount_minor
        bigint target_amount_minor
        text idempotency_key UK
        text status
    }

    PAYMENTS {
        uuid id PK
        uuid account_id FK
        uuid user_id
        text provider "stripe | globalpayments"
        text order_id UK
        text gateway_transaction_id
        bigint amount_minor
        text currency
        text status
        text idempotency_key UK
    }

    API_IDEMPOTENCY_KEYS {
        uuid id PK
        text scope
        text idempotency_key
        text request_hash
        jsonb response_json
    }

    AUDIT_LOGS {
        uuid id PK
        text actor_id
        text action
        text entity_type
        text entity_id
        jsonb details_redacted
    }
```

---

## 3. Phase 1 Scenario Test Matrix

| ID | Category | Scenario | Expected Result | Automated Test |
|---|---|---|---|---|
| P1-01 | Auth / JWT | Valid Supabase HS256 JWT (`aud=authenticated`, `aal=aal2`) | Extracts `user_id`, `email`, and `is_step_up_aal2=True` | `test_supabase_jwt_verification_claims_expiry_audience_and_tampering` |
| P1-02 | Auth / JWT | Tampered signature, expired `exp`, or wrong `aud` | Rejected with `JwtVerificationError` / HTTP `401` | `test_supabase_jwt_verification_claims_expiry_audience_and_tampering` |
| P1-03 | Provider | `PAYMENT_PROVIDER=stripe` test mode via factory (`sk_test_...`) | Instantiates `StripeProvider` and creates test checkout session | `test_stripe_test_mode_is_first_provider_via_factory` |
| P1-04 | Validation | Transfer missing `Idempotency-Key` | Rejected with `IdempotencyMissingError` / HTTP `400` | `test_double_entry_transfer_and_frozen_funds_and_missing_idempotency` |
| P1-05 | Ledger / Holds | Attempt to transfer above `balance_minor - frozen_minor` | Rejected; frozen dispute funds untouched; available transfers succeed | `test_double_entry_transfer_and_frozen_funds_and_missing_idempotency` |
| P1-06 | Concurrency | 20 threads race to debit `1000` each from `10000` EUR account | Strictly 10 succeed, 10 fail, `balance_minor=0`, 10 balanced journals | `test_concurrent_transfers_prevent_overdraft_via_row_locking` |
| P1-07 | Concurrency | 12 concurrent bidirectional `A -> B` and `B -> A` transfers | Zero deadlocks via sorted lock order; `A + B` funds conserved | `test_concurrent_bidirectional_transfers_no_deadlock` |
| P1-08 | Idempotency | 10 parallel retries with same `Idempotency-Key` | Exactly 1 journal created; identical `transfer_id` returned | `test_concurrent_idempotent_retries_and_parameter_conflict` |
| P1-09 | Idempotency | Same `Idempotency-Key` replayed with different `amount_minor` | Rejected with `IdempotencyConflictError` / HTTP `409` | `test_concurrent_idempotent_retries_and_parameter_conflict` |
| P1-10 | Schema / RLS | Supabase RLS (`0006`) + append-only triggers | Authenticated users read only own rows; client writes & ledger mutations blocked | `supabase/migrations/0006_phase1_supabase_rls_and_lock_functions.sql` |
