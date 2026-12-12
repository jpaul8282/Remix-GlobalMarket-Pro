-- Phase 4: Token Storage (No PAN) & Recurring Billing Engine Tables

ALTER TABLE payments
    ADD COLUMN IF NOT EXISTS save_payment_method BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS stored_credential_consent_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS plans (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    interval TEXT NOT NULL CHECK (interval IN ('monthly', 'annual', 'free')),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS plan_prices (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id UUID NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    currency CHAR(3) NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor >= 0),
    vat_bps INT NOT NULL DEFAULT 2100 CHECK (vat_bps >= 0 AND vat_bps <= 10000),
    UNIQUE (plan_id, currency)
);

CREATE TABLE IF NOT EXISTS payment_methods (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    provider TEXT NOT NULL CHECK (provider IN ('stripe', 'globalpayments')),
    token TEXT NOT NULL,
    payer_ref TEXT,
    method TEXT NOT NULL DEFAULT 'card',
    brand TEXT NOT NULL DEFAULT 'CARD',
    last4 VARCHAR(4) NOT NULL DEFAULT '',
    exp_mmyy VARCHAR(7) NOT NULL DEFAULT '',
    consent_given BOOLEAN NOT NULL DEFAULT FALSE CHECK (consent_given = TRUE),
    consent_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    is_default BOOLEAN NOT NULL DEFAULT TRUE,
    status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'revoked', 'expired')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, provider, token)
);

CREATE TABLE IF NOT EXISTS subscriptions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    plan_id UUID NOT NULL REFERENCES plans(id),
    payment_method_id UUID REFERENCES payment_methods(id),
    currency CHAR(3) NOT NULL DEFAULT 'EUR',
    status TEXT NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'past_due', 'requires_action', 'downgraded', 'canceled')),
    current_period_start TIMESTAMPTZ NOT NULL,
    current_period_end TIMESTAMPTZ NOT NULL,
    cancel_at_period_end BOOLEAN NOT NULL DEFAULT FALSE,
    grace_until TIMESTAMPTZ,
    retry_count INT NOT NULL DEFAULT 0,
    first_failed_at TIMESTAMPTZ,
    next_retry_at TIMESTAMPTZ,
    last_invoice_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_subscriptions_due
    ON subscriptions (status, current_period_end, next_retry_at);

CREATE TABLE IF NOT EXISTS invoices (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_number TEXT NOT NULL UNIQUE,
    subscription_id UUID NOT NULL REFERENCES subscriptions(id),
    user_id UUID NOT NULL,
    currency CHAR(3) NOT NULL,
    subtotal_minor BIGINT NOT NULL CHECK (subtotal_minor >= 0),
    vat_bps INT NOT NULL DEFAULT 2100,
    vat_minor BIGINT NOT NULL CHECK (vat_minor >= 0),
    total_minor BIGINT NOT NULL CHECK (total_minor >= 0),
    status TEXT NOT NULL DEFAULT 'open'
        CHECK (status IN ('open', 'paid', 'past_due', 'requires_action', 'void')),
    payment_order_id TEXT,
    gateway_transaction_id TEXT,
    auth_challenge_token TEXT UNIQUE,
    auth_challenge_url TEXT,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    paid_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS billing_notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    subscription_id UUID REFERENCES subscriptions(id),
    notification_type TEXT NOT NULL,
    recipient_email TEXT NOT NULL,
    subject TEXT NOT NULL,
    body TEXT NOT NULL,
    action_url TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
