# Architecture Overview & Entity-Relationship Diagram (Phase 1)

> **Scope & Disclaimer**: Simulated digital banking MVP for demo and educational purposes only. Uses an internal double-entry integer-cent ledger and **Stripe Test Mode** (`sk_test_...` / `pk_test_...`). No real money movement, no live banking licenses, and no real bank credentials.

---

## 1. High-Level System Architecture

```text
+-------------------------------------------------------------------+
|                     Next.js 15 App Router UI                      |
|  Tailwind CSS + shadcn/ui • EN/NL i18n • Light/Dark • WCAG AA     |
+---------------------------------+---------------------------------+
                                  | HTTPS + httpOnly Cookie + CSRF
                                  v
+-------------------------------------------------------------------+
|                   Next.js Middleware & Route Handlers             |
|  - Security Headers (CSP, HSTS, nosniff, Referrer-Policy)         |
|  - Strict Origin / CORS & Double-Submit CSRF Verification         |
|  - DB-Backed Rate Limiter & 5-Attempt Account Lockout             |
|  - Zod Schema Validation on Every Request & Response              |
+--------+-----------------------------+-------------------+--------+
         |                             |                   |
         v                             v                   v
+------------------+        +--------------------+  +---------------+
| Auth & 2FA Core  |        | Double-Entry Core  |  | Stripe Test   |
| - Argon2id Hash  |        | - SELECT FOR UPDATE|  | - Checkout    |
| - RFC 6238 TOTP  |        | - Balanced Rows    |  | - iDEAL/Card/ |
| - Step-Up (>€500)|        | - Idempotency Keys |  |   SEPA Debit  |
| - Session Tokens |        | - BigInt Cents     |  | - Webhook Sig |
+--------+---------+        +----------+---------+  +-------+-------+
         |                             |                    |
         +-----------------------------+--------------------+
                                       |
                                       v
+-------------------------------------------------------------------+
|                PostgreSQL 16 (Prisma ORM + Migrations)            |
|  - Row-Level Locking (FOR UPDATE) + Serializable Ledger Txns      |
|  - CHECK Constraints (non-negative customer balances, >0 entries) |
|  - Append-Only Tamper-Evident AuditLog (SHA-256 hash chain)       |
+-------------------------------------------------------------------+
```

---

## 2. Entity-Relationship Diagram (ERD)

```mermaid
erDiagram
    User ||--o{ Session : "holds"
    User ||--o{ BankAccount : "owns"
    User ||--o{ VirtualCard : "controls"
    User ||--o{ LedgerTransaction : "initiates"
    User ||--o{ AuditLog : "performs_or_targets"

    BankAccount ||--o{ LedgerEntry : "records"
    BankAccount ||--o{ VirtualCard : "funds"
    LedgerTransaction ||--|{ LedgerEntry : "contains_balanced_pairs"

    User {
        string id PK "cuid"
        string email UK
        string passwordHash "Argon2id"
        string fullName
        enum role "CUSTOMER | ADMIN"
        enum preferredLocale "NL | EN"
        string totpSecretEncrypted "AES-256-GCM"
        boolean totpEnabled
        int failedLoginAttempts
        datetime lockedUntil
        boolean isFrozen
        datetime gdprDeletedAt
        datetime createdAt
        datetime updatedAt
    }

    Session {
        string id PK "cuid"
        string tokenHash UK "SHA-256"
        string userId FK
        boolean twoFactorVerified
        datetime lastStepUpAt
        string ipAddress
        string userAgent
        datetime expiresAt
        datetime createdAt
    }

    BankAccount {
        string id PK "cuid"
        string userId FK "nullable for system clearing"
        string iban UK "MOD-97 validated"
        enum currency "EUR | USD | GBP"
        enum accountType "CHECKING | SUB_ACCOUNT | SYSTEM_CLEARING"
        bigint balanceCents "Integer minor units"
        boolean isSystem
        boolean isFrozen
        datetime createdAt
        datetime updatedAt
    }

    LedgerTransaction {
        string id PK "cuid"
        string idempotencyKey UK
        enum type "TOPUP | INTERNAL_TRANSFER | FEE | ADMIN_ADJUSTMENT"
        enum status "PENDING | POSTED | FAILED | REVERSED"
        enum currency "EUR | USD | GBP"
        bigint amountCents "Positive integer minor units"
        string initiatorUserId FK
        string reference
        boolean flaggedForReview
        string flagReason
        json metadata
        datetime createdAt
    }

    LedgerEntry {
        string id PK "cuid"
        string transactionId FK
        string accountId FK
        enum direction "DEBIT | CREDIT"
        bigint amountCents "Positive integer minor units"
        bigint balanceAfterCents
        datetime createdAt
    }

    VirtualCard {
        string id PK "cuid"
        string userId FK
        string accountId FK
        string last4
        string cardholderName
        int expiryMonth
        int expiryYear
        boolean isFrozen
        bigint monthlyLimitCents
        bigint spentThisMonthCents
        datetime createdAt
        datetime updatedAt
    }

    StripeWebhookEvent {
        string id PK "cuid"
        string stripeEventId UK
        string eventType
        string checkoutSessionId
        string paymentIntentId
        json payload
        datetime processedAt
    }

    AuditLog {
        string id PK "cuid"
        string actorUserId FK
        string targetUserId FK
        string action
        enum severity "INFO | WARN | CRITICAL"
        string ipAddress
        string userAgent
        json metadata
        string previousHash
        string integrityHash
        datetime createdAt
    }

    RateLimitBucket {
        string key PK
        datetime windowStart
        int count
        datetime updatedAt
    }
```

---

## 3. Core Invariants Enforced at Phase 1
1. **Strict Money Representation**: Every monetary column is stored as PostgreSQL `BIGINT` minor units (cents); floats are prohibited in DB, API schemas, and domain math.
2. **One Primary EUR Checking Account Per Customer**: Enforced by `(userId, currency)` uniqueness and application rules, with optional `USD`/`GBP` sub-accounts.
3. **System Clearing Accounts for Double-Entry Top-Ups**: Stripe top-ups debit an explicit `SYSTEM_CLEARING` account for that currency and credit the customer account inside a single ACID transaction so `SUM(DEBIT) === SUM(CREDIT)` always holds globally.
4. **Defense-in-Depth Auth**:
   - Argon2id password hashing (`memoryCost: 65536`, `timeCost: 3`).
   - AES-256-GCM encrypted TOTP secrets (`RFC 6238`).
   - SHA-256 hashed session tokens stored in DB; raw tokens live solely in `HttpOnly`, `SameSite=Lax`, `Secure` (prod) cookies.
   - Account lockout after 5 consecutive failed logins (`15 minutes`) + rate limiting on auth & transfer routes.
   - Immutable SHA-256 chained `AuditLog` entries on registration, logins, lockouts, 2FA setup/step-up, freezes, transfers, and admin actions.
