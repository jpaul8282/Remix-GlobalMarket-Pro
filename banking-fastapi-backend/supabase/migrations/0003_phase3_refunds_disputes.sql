-- Phase 3: Refunds and Chargeback/Dispute tracking
CREATE TABLE IF NOT EXISTS refunds (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NOT NULL REFERENCES payments(id),
    order_id TEXT NOT NULL,
    gateway_refund_id TEXT NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency CHAR(3) NOT NULL CHECK (currency = UPPER(currency)),
    reason TEXT NOT NULL DEFAULT 'requested_by_admin',
    status TEXT NOT NULL DEFAULT 'succeeded' CHECK (status IN ('pending', 'succeeded', 'failed')),
    idempotency_key TEXT NOT NULL UNIQUE,
    actor_id TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS disputes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NOT NULL REFERENCES payments(id),
    order_id TEXT NOT NULL,
    account_id UUID NOT NULL REFERENCES accounts(id),
    gateway_dispute_id TEXT NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency CHAR(3) NOT NULL CHECK (currency = UPPER(currency)),
    reason TEXT NOT NULL,
    source TEXT NOT NULL CHECK (source IN ('webhook', 'manual_admin')),
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'won', 'lost')),
    flagged_for_admin BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ,
    UNIQUE (payment_id, gateway_dispute_id)
);

CREATE INDEX IF NOT EXISTS idx_disputes_open_flagged
    ON disputes (status, flagged_for_admin, created_at DESC);
