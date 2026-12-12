-- Phase 3: Payment compliance deduplication & flagged transaction admin triage

ALTER TABLE flagged_transactions
    ADD COLUMN IF NOT EXISTS reviewed_by TEXT,
    ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS resolution_note TEXT NOT NULL DEFAULT '';

CREATE UNIQUE INDEX IF NOT EXISTS uq_flagged_transactions_transfer_rule
    ON flagged_transactions (transfer_id, rule)
    WHERE transfer_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_flagged_transactions_payment_rule
    ON flagged_transactions (payment_id, rule)
    WHERE payment_id IS NOT NULL;

-- open_dispute_and_freeze moves funds from balance_minor to frozen_minor + system:dispute_reserve;
-- 0001 CHECK (balance_minor >= 0) and CHECK (frozen_minor >= 0) remain enforced.
ALTER TABLE accounts
    DROP CONSTRAINT IF EXISTS chk_accounts_available_non_negative;
