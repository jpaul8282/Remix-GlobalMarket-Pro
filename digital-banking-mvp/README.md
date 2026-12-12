# NovaBank Demo — MVP Full-Stack Digital Banking App

> **DEMO NOTICE — SIMULATED LEDGER & STRIPE TEST MODE ONLY**
> This application is a demonstration MVP using a simulated double-entry PostgreSQL ledger and **Stripe Test Mode** (`sk_test_...` / `rk_test_...`). No real money moves, no real SEPA/SWIFT rails are connected, and no real bank credentials are used.

---

## 1. Architecture & Deliverables Map

- **Architecture Overview & ERD**: [`docs/ARCHITECTURE_AND_ERD.md`](./docs/ARCHITECTURE_AND_ERD.md)
- **Database Schema & Migrations**: [`prisma/schema.prisma`](./prisma/schema.prisma), [`prisma/migrations/202612030001_init/migration.sql`](./prisma/migrations/202612030001_init/migration.sql)
- **Seed Script (3 demo users + 3 months of transactions + admin)**: [`prisma/seed.ts`](./prisma/seed.ts)
- **Ledger & Banking Core**: [`src/lib/ledger.ts`](./src/lib/ledger.ts), [`src/lib/iban.ts`](./src/lib/iban.ts), [`src/lib/money.ts`](./src/lib/money.ts)
- **Auth, Crypto, TOTP & Security**: [`src/lib/crypto.ts`](./src/lib/crypto.ts), [`src/lib/totp.ts`](./src/lib/totp.ts), [`src/lib/session.ts`](./src/lib/session.ts), [`src/lib/security.ts`](./src/lib/security.ts), [`src/lib/audit.ts`](./src/lib/audit.ts)
- **Stripe Test Mode & Signed Webhooks**: [`src/lib/stripe.ts`](./src/lib/stripe.ts), [`src/app/api/topups/checkout/route.ts`](./src/app/api/topups/checkout/route.ts), [`src/app/api/webhooks/stripe/route.ts`](./src/app/api/webhooks/stripe/route.ts)
- **Customer & Admin UI**: [`src/app/page.tsx`](./src/app/page.tsx), [`src/app/dashboard/page.tsx`](./src/app/dashboard/page.tsx), [`src/app/admin/page.tsx`](./src/app/admin/page.tsx)
- **Unit & E2E Tests + CI**: [`tests/unit/ledger-and-transfer.test.ts`](./tests/unit/ledger-and-transfer.test.ts), [`tests/e2e/banking-flow.spec.ts`](./tests/e2e/banking-flow.spec.ts), [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)

---

## 2. Local Development Setup

### Prerequisites
- Node.js 20+ (22 recommended)
- Docker & Docker Compose
- Stripe CLI (`stripe`) for local webhook forwarding

### Step-by-step Setup
1. **Navigate to the project directory**:
   ```bash
   cd digital-banking-mvp
   ```
2. **Start PostgreSQL via Docker Compose**:
   ```bash
   docker compose up -d postgres
   ```
3. **Configure Environment Variables**:
   ```bash
   cp .env.example .env
   ```
   Fill in strong values in `.env`:
   - `DATABASE_URL` (matches `docker-compose.yml` defaults if using Docker)
   - `SESSION_HMAC_SECRET` (32+ random bytes hex/base64)
   - `TOTP_ENCRYPTION_KEY_HEX` (64 hex chars / 32 bytes for AES-256-GCM)
   - `STRIPE_SECRET_KEY` (must start with `sk_test_` or `rk_test_`)
   - `STRIPE_WEBHOOK_SECRET` (`whsec_...` from Stripe CLI output below)
4. **Install dependencies, generate Prisma client, migrate & seed**:
   ```bash
   npm install
   npx prisma generate
   npx prisma migrate deploy
   npm run prisma:seed
   ```
5. **Run the development server**:
   ```bash
   npm run dev
   ```
   Open `http://localhost:3000`.

### Full Stack in Docker
```bash
docker compose up --build
```

---

## 3. Seeded Demo Accounts

Run `npm run prisma:seed` to populate 3 customers with 3 months of balanced double-entry transactions, USD/GBP sub-accounts, virtual cards, and compliance flags, plus 1 admin account:

| Role | Email | Default Password (override via env) | EUR IBAN |
| --- | --- | --- | --- |
| Customer (NL) | `alice@novabank.demo` | `DemoBank2026!` (`SEED_DEMO_PASSWORD`) | `NL34NVBK1000000001` (+ USD sub-account) |
| Customer (EN) | `bram@novabank.demo` | `DemoBank2026!` (`SEED_DEMO_PASSWORD`) | `NL75NVBK2000000001` (+ GBP sub-account) |
| Customer (EN) | `claire@novabank.demo` | `DemoBank2026!` (`SEED_DEMO_PASSWORD`) | *(see `/api/accounts` or Admin directory)* |
| Admin | `admin@novabank.demo` | `AdminDemo2026!` (`ADMIN_BOOTSTRAP_PASSWORD`) | `/admin` compliance console |

---

## 4. Stripe CLI Webhooks & Test Mode Top-Up Flow

Top-ups **never credit an account on redirect**. Funds are posted as a balanced double-entry ledger transaction (`SYSTEM_STRIPE_CLEARING_<CCY>` → Customer Account) **only after** `/api/webhooks/stripe` verifies the `Stripe-Signature` header and deduplicates the `StripeWebhookEvent.id`.

### Forward Webhooks Locally
```bash
stripe login
stripe listen --forward-to localhost:3000/api/webhooks/stripe
```
Copy the printed `whsec_...` signing secret into `STRIPE_WEBHOOK_SECRET` in `.env` and restart `npm run dev`.

### Testing Payment Methods (Stripe Test Mode)
1. **Card (EUR, USD, GBP)**:
   - Select **Card** in the **Top Up** tab.
   - Use Stripe test card `4242 4242 4242 4242`, any future expiry, any 3-digit CVC.
   - Checkout completes immediately (`checkout.session.completed`) → webhook credits balance.
2. **iDEAL (EUR only)**:
   - Select **iDEAL (EUR)** in the **Top Up** tab.
   - On Stripe's hosted test page, authorize the mock iDEAL bank → `checkout.session.completed` fires and credits EUR.
3. **SEPA Direct Debit (EUR only)**:
   - Select **SEPA Debit** in the **Top Up** tab.
   - Use Stripe test IBAN `NL39RABO0300065264` (or `DE89370400440532013000`).
   - Initial session stays `unpaid` until Stripe settles asynchronously via `checkout.session.async_payment_succeeded` (or simulate via `stripe trigger checkout.session.async_payment_succeeded`). If `async_payment_failed` fires, no balance is credited and an audit event is recorded.

---

## 5. Quality Checks & Test Suites

```bash
npm run typecheck
npm run lint
npm run format:check
npm test              # Vitest unit tests (double-entry ledger, IBAN MOD-97, minor-unit money, flagging)
npx playwright install --with-deps chromium
npm run test:e2e      # E2E: register -> signed Stripe webhook top-up -> IBAN transfer -> CSV export
```

---

## 6. Security, PSD2/SCA Assumptions & GDPR Flow

### PSD2 & Strong Customer Authentication (SCA) Assumptions
- **Possession + Knowledge / Inherence**: Password authentication (`argon2id`) combined with RFC 6238 TOTP 2FA (`AES-256-GCM` encrypted secret at rest).
- **Dynamic Linking / Step-Up SCA**: Transfers strictly above **€500.00 (`50,000` cents)** enforce mandatory step-up TOTP verification bound to an active session (`STEP_UP_TTL_MS`), plus a mandatory **Review Screen** displaying recipient name, IBAN, fee (`€0.00`), and exact amount before confirmation.
- **Anti-Fraud & Velocity Monitoring**: Transfers `> €5,000.00` (`500,000` cents) or `>= 5` transfers within 10 minutes are automatically flagged (`flaggedForReview = true`) for Admin compliance review.
- **Brute-Force & Abuse Controls**: DB-backed sliding-window rate limits on auth and transfer routes, plus automatic **15-minute account lockout after 5 consecutive failed logins**.
- **HTTP Hardening**: Double-submit CSRF cookie + `X-CSRF-Token` validation, strict `Origin` CORS validation, `HttpOnly`/`SameSite=Lax` cookies, CSP, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, and formula-injection sanitization in CSV exports.

### GDPR / AVG Data Export & Erasure Flow
- **Right of Access / Portability (`GET /api/user/gdpr`)**: Exports authenticated user profile, bank accounts, virtual cards, and transaction entries as downloadable JSON (`Content-Disposition: attachment`).
- **Right to Erasure (`DELETE /api/user/gdpr`)**:
  1. Verifies all customer accounts hold **zero balance (`0n`)** so financial integrity is preserved.
  2. Anonymizes PII (`email`, `fullName`), disables 2FA, freezes accounts/cards, revokes all active sessions, and appends a hash-chained `GDPR_ACCOUNT_ANONYMIZED` record to `AuditLog`.
  3. Immutable financial ledger rows (`ledger_transactions`, `ledger_entries`) retain numeric accounting integrity without personal identifiers, satisfying European AML/statutory bookkeeping retention requirements alongside GDPR Art. 17(3)(b).

---

## 7. Before Going to Production Checklist

- [ ] **Licensing & Banking Rails**: Obtain EMI/banking authorization (e.g., DNB / BaFin / PSD2 AISP-PISP license) and replace simulated internal IBAN generation with regulated SEPA Instant / TARGET2 clearing integrations.
- [ ] **Dedicated HSM / KMS**: Move `SESSION_HMAC_SECRET` and `TOTP_ENCRYPTION_KEY_HEX` into AWS KMS / GCP KMS / HashiCorp Vault with key rotation; never store encryption keys in `.env` files.
- [ ] **Live Payment Processing**: Replace `sk_test_` / `whsec_test_` with live Stripe keys (or direct acquiring/SEPA provider), enforce TLS termination & HSTS preloading, and enable Stripe Radar / 3DS2 enforcement.
- [ ] **Audit Log WORM Storage**: Stream `AuditLog` hash chains asynchronously to append-only object storage (e.g., S3 Object Lock) so even database superusers cannot rewrite historical logs.
- [ ] **Redis Rate Limiting & Session Store**: Move `RateLimitBucket` to Redis/Upstash for sub-millisecond distributed enforcement behind a WAF/CDN.
- [ ] **Recovery Codes & KYC/AML**: Add TOTP backup recovery codes, email verification, sanctions/PEP screening, and automated SAR/STR reporting workflows before onboarding live customers.
- [ ] **Independent Security Audit**: Run external penetration testing, dependency SCA (`npm audit`), SAST/DAST gates, and database backup/DR drills.
