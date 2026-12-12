# GlobalMarket Pro Payment Simulation — Phase 3 Architecture & Test Matrix

## 1. Phase 3 Scope Overview

Phase 3 connects inbound payment top-ups, verified webhooks, AML compliance flagging, stale-payment reconciliation, refunds, and chargeback/dispute freezes across both interchangeable `PaymentProvider` adapters (`stripe` and `globalpayments`):

1. **Checkout & Non-Crediting Customer Return (`TopupCheckoutService`, `webhooks.py`)**
   - `POST /topups/checkout` enforces `Idempotency-Key`, rate limiting, per-currency/method validation, and step-up 2FA above EUR 500 (`50_000` minor units).
   - Customer return URLs (`/payments/stripe/response`, `/payments/globalpayments/response` `GET` & `POST`) verify gateway signatures and return UI state (`processing` / `failed` / `requires_action`) without mutating account balances.
2. **Authoritative Webhook Settlement & Top-Up Compliance (`GlobalPaymentsWebhookService`, `ComplianceMonitoringService`)**
   - `POST /webhooks/stripe` and `POST /webhooks/globalpayments` verify constant-time HMAC signatures + replay timestamps, enforce `order_id`/`amount_minor`/`currency` parity, deduplicate in `gp_events`, credit the double-entry ledger atomically, and enqueue failures to `gp_dead_letter_events`.
   - Settled top-ups exceeding EUR 5,000 (`500_000` minor units) automatically emit a deduplicated `large_amount` record in `flagged_transactions` (`uq_flagged_transactions_payment_rule`) and an immutable `audit_logs` entry.
3. **Admin RBAC, Refunds, Disputes, Reconciliation & Compliance Triage (`admin_payments.py`, `dependencies.py`)**
   - Admin endpoints (`/payments/{id}/refund`, `/payments/{id}/dispute`, `/admin/disputes`, `/admin/reconcile`, `/admin/flagged-transactions/{flag_id}/resolve`) verify Supabase Bearer JWTs via `require_admin_actor` (strictly requiring `admin` or `service_role` claims in `APP_ENV=production`).
   - Partial/full idempotent refunds write reversing double-entry ledger journals; webhook or manual chargebacks freeze `frozen_minor` until resolved (`won` releases hold; `lost` writes off principal).
   - `ReconciliationService` settles/fails payments stuck `pending` beyond 15 minutes.

---

## 2. Phase 3 Scenario Test Matrix

| ID | Category | Scenario | Expected Result | Automated Test |
|---|---|---|---|---|
| P3-01 | Top-Up / Return | Customer return URL called with valid signature for `StripeProvider` & `GlobalPaymentsProvider` | Returns `ui_state="processing"` and credits `0` minor units | `test_topup_return_never_credits_and_webhook_settles_with_compliance_flag` |
| P3-02 | Compliance | Verified webhook settles a top-up `> EUR 5,000` (`500_001` minor units) | Account credited once; `flagged_transactions` records `rule="large_amount"` linked to `payment_id` | `test_topup_return_never_credits_and_webhook_settles_with_compliance_flag` |
| P3-03 | Idempotency | Duplicate webhook replayed for the same settled `> EUR 5,000` top-up | Ignored via `gp_events`; balance and `flagged_transactions` row are not duplicated | `test_topup_return_never_credits_and_webhook_settles_with_compliance_flag` |
| P3-04 | Triage / Audit | Admin resolves open flag (`cleared` / `escalated`) and tries invalid status or unknown ID | Updates `reviewed_by`, `reviewed_at`, `resolution_note`, logs `compliance.flag_resolved`; invalid inputs rejected | `test_compliance_flag_triage_resolution_and_validation` |
| P3-05 | Refunds / Disputes | Partial refund + duplicate retry + dispute freeze + `won`/`lost` resolution | Reverses ledger accurately, blocks over-refund, freezes & restores/writes off funds cleanly | `test_refunds_disputes_and_reconciliation_preserve_double_entry_invariants` |
| P3-06 | Reconciliation | Stale `pending` payment (`> 15 min`) queried against provider status API | Settles account cleanly and double-entry ledger invariants hold (`balanced=True`) | `test_refunds_disputes_and_reconciliation_preserve_double_entry_invariants` |
