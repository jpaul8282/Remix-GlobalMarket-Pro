-- Phase 2: IBAN routing on accounts & AML/Fraud compliance flagging (large_amount, velocity)

ALTER TABLE accounts
    ADD COLUMN IF NOT EXISTS iban TEXT UNIQUE;

CREATE INDEX IF NOT EXISTS idx_accounts_iban
    ON accounts (iban)
    WHERE iban IS NOT NULL;

CREATE TABLE IF NOT EXISTS flagged_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transfer_id UUID REFERENCES transfers(id),
    payment_id UUID REFERENCES payments(id),
    user_id UUID NOT NULL,
    account_id UUID REFERENCES accounts(id),
    rule TEXT NOT NULL CHECK (rule IN ('large_amount', 'velocity', 'sanctions_check', 'manual_review')),
    severity TEXT NOT NULL DEFAULT 'medium' CHECK (severity IN ('low', 'medium', 'high', 'critical')),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency CHAR(3) NOT NULL CHECK (currency = UPPER(currency)),
    details_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'reviewed', 'cleared', 'escalated')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_flagged_transactions_created
    ON flagged_transactions (created_at DESC);

CREATE INDEX IF NOT EXISTS idx_flagged_transactions_rule_status
    ON flagged_transactions (rule, status);

ALTER TABLE flagged_transactions ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS flagged_transactions_no_client_access ON flagged_transactions;
CREATE POLICY flagged_transactions_no_client_access ON flagged_transactions
    FOR ALL TO authenticated, anon
    USING (false) WITH CHECK (false);
