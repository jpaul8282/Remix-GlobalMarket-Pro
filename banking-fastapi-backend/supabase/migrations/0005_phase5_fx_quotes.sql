-- Phase 5: Explicit FX Quotes (30s TTL) & Multi-Currency Transfers

CREATE TABLE IF NOT EXISTS fx_quotes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    source_currency CHAR(3) NOT NULL,
    target_currency CHAR(3) NOT NULL,
    source_amount_minor BIGINT NOT NULL CHECK (source_amount_minor > 0),
    target_amount_minor BIGINT NOT NULL CHECK (target_amount_minor > 0),
    mid_rate NUMERIC(18, 8) NOT NULL,
    margin_bps INT NOT NULL CHECK (margin_bps >= 0),
    effective_rate NUMERIC(18, 8) NOT NULL,
    status TEXT NOT NULL DEFAULT 'quoted' CHECK (status IN ('quoted', 'consumed', 'expired')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (source_currency <> target_currency)
);

CREATE TABLE IF NOT EXISTS transfers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    source_account_id UUID NOT NULL REFERENCES accounts(id),
    target_account_id UUID NOT NULL REFERENCES accounts(id),
    source_currency CHAR(3) NOT NULL,
    target_currency CHAR(3) NOT NULL,
    source_amount_minor BIGINT NOT NULL CHECK (source_amount_minor > 0),
    target_amount_minor BIGINT NOT NULL CHECK (target_amount_minor > 0),
    fx_quote_id UUID REFERENCES fx_quotes(id),
    fx_rate NUMERIC(18, 8),
    fx_margin_bps INT,
    quote_expires_at TIMESTAMPTZ,
    idempotency_key TEXT NOT NULL UNIQUE,
    status TEXT NOT NULL DEFAULT 'settled' CHECK (status IN ('settled', 'failed')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_fx_quotes_user_expiry
    ON fx_quotes (user_id, expires_at);
