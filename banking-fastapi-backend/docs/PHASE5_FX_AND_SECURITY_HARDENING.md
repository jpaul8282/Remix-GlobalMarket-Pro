# GlobalMarket Pro — Phase 5: Multi-Currency FX, Admin Observability & Security Hardening

> **Environment Notice**: Uses sandbox/test credentials only (`Stripe test mode` and `Global Payments sandbox`).

---

## 1. Phase 5 Deliverables

| Component | Module / Path | Purpose |
|---|---|---|
| FX Quote Lookup | `app/services/fx_service.py` (`get_quote_for_user`) & `app/api/routes/fx.py` (`GET /fx/quotes/{quote_id}`) | Owner-scoped inspection of explicit 30-second FX quotes with live expiration status |
| Multi-Currency Minor Units | `config/gp_methods.json` & `app/services/fx_service.py` | Integer minor-unit precision across 0-decimal (`JPY`, `KRW`, `VND`), 2-decimal (`EUR`, `USD`, `GBP`, `CHF`), and 3-decimal (`KWD`, `BHD`, `OMR`, `JOD`) accounts |
| Account IBAN Visibility | `app/api/routes/ledger.py` (`GET /accounts`) | Returns each owned account's assigned `iban` alongside `balance_minor`, `frozen_minor`, and `available_minor` |
| Ledger Audit Protection | `app/api/routes/ledger.py` (`GET /ledger/verify`) | Gates global double-entry invariant verification behind `require_admin_actor` |
| Admin DLQ & Audit Inspection | `app/api/routes/admin_payments.py` & `app/storage/repository.py` | Adds `POST /admin/webhooks/retry-dead-letters`, `GET /admin/dead-letters`, and `GET /admin/audit-logs` behind verified `admin`/`service_role` JWT RBAC |
| Defensive Audit Log Redaction | `app/storage/repository.py` (`write_audit_log`) | Enforces `redact_payload(...)` inside both SQLite and Postgres repositories before persisting audit JSONB payloads |
| HTTP Security Headers | `app/main.py` | Sets `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store` on all responses |

---

## 2. Explicit FX Quoting & Double-Entry Accounting

1. **No Silent Conversions**: Cross-currency transfers (`src_acct.currency != dst_acct.currency`) reject requests lacking an explicit `fx_quote_id` with HTTP `400` (`SilentConversionError`).
2. **30-Second Quote TTL**: Quotes store `mid_rate`, `margin_bps` (default `50` bps), `effective_rate`, `target_amount_minor` rounded half-up to the target currency's exact minor-unit exponent (`0`, `2`, or `3` decimals), and `expires_at = created_at + 30s`. `GET /fx/quotes/{quote_id}` and `POST /transfers` both enforce strict owner verification and report/reject expired quotes (`400 FxQuoteExpiredError`).
3. **Per-Currency Balanced FX Journals**: Every cross-currency conversion writes **two balanced zero-sum journals** under `reference_type='fx_conversion'`:
   - Journal A (`src_cur`): `DEBIT` user source account, `CREDIT` `fx_desk:<SRC>`.
   - Journal B (`dst_cur`): `DEBIT` `fx_desk:<DST>`, `CREDIT` user target account.

---

## 3. Hardening & Observability Guarantees

- **Zero Unredacted Secrets**: `BankingRepository.write_audit_log` automatically passes `details_redacted` through `app.core.redaction.redact_payload`, redacting `authorization`, `sha256hash`, `sha1hash`, `stripe-signature`, `secret`, `token`, `password`, `iban`, `email`, `pan`/`card_number`, and masking `last4`/`saved_pmt_digits`.
- **Parameterized Admin Queries**: `list_dead_letters(limit)` and `list_audit_logs(limit)` clamp `limit` (`1..500`) and bind SQL parameters (`?` / `%s`), preventing SQL injection and unbounded result-set amplification.
- **Least-Privilege Endpoints**: All administrative observability endpoints (`/ledger/verify`, `/admin/dead-letters`, `/admin/audit-logs`, `/admin/webhooks/retry-dead-letters`, `/admin/reconcile`, `/admin/disputes/*`, `/admin/flagged-transactions/*`) enforce `require_admin_actor` / `require_compliance_reader`.

---

## 4. Phase 5 Scenario Test Matrix

| ID | Scenario | Expected Behavior | Test Coverage |
|---|---|---|---|
| P5-1 | Create & inspect FX quote (`GET /fx/quotes/{id}`) | Owner receives `status='quoted'`; non-owner raises `PermissionError` (`403`); missing raises `KeyError` (`404`) | `test_get_quote_for_user_owner_and_expiry` |
| P5-2 | Inspect FX quote after 30s TTL | `get_quote_for_user(..., now=t+31s)` returns `status='expired'`; `execute_transfer` raises `FxQuoteExpiredError` | `test_get_quote_for_user_owner_and_expiry` |
| P5-3 | Cross-currency `EUR -> JPY` (0-decimal) & `EUR -> KWD` (3-decimal) | Precise minor-unit conversions (`ROUND_HALF_UP`), consumed single-use quotes, balanced `fx_desk:*` journals | `test_multicurrency_fx_precision_and_ledger_balance` |
| P5-4 | Defensive audit-log redaction in repository | Calling `write_audit_log` with raw `authorization`, `sha256hash`, `token`, `email`, `iban` stores `[REDACTED]` in SQLite/JSONB | `test_write_audit_log_auto_redacts_secrets_and_pii` |
| P5-5 | Dead-letter listing & retry replay | Failed webhook enters DLQ; due DLQ event replays cleanly, settles account + clears backlog via `retry_due_dead_letters()` | `test_dead_letter_listing_and_retry_resolution` |
| P5-6 | Global invariant check across mixed lifecycle | Top-up + FX (`EUR -> JPY -> KWD`) + refund + same-currency transfer report `balanced=True`, zero `unbalanced_journals` | `test_full_lifecycle_double_entry_invariants` |
