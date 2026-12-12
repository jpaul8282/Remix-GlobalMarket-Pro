-- Phase 1 Foundation Hardening: Supabase Row-Level Security (RLS),
-- immutable double-entry ledger triggers, balance constraints, and deadlock-free row locking helpers.

-- 1. Enforce available balance >= 0 (balance_minor >= frozen_minor)
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_accounts_available_non_negative'
    ) THEN
        ALTER TABLE accounts
            ADD CONSTRAINT chk_accounts_available_non_negative
            CHECK (balance_minor >= frozen_minor);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ledger_entries_journal
    ON ledger_entries (journal_id);

CREATE INDEX IF NOT EXISTS idx_transfers_user_created
    ON transfers (user_id, created_at DESC);

-- 2. Enforce append-only immutability on double-entry ledger_entries
CREATE OR REPLACE FUNCTION prevent_ledger_entry_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only and immutable';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_ledger_entries_no_update ON ledger_entries;
CREATE TRIGGER trg_ledger_entries_no_update
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_ledger_entry_mutation();

-- 3. Enable Row-Level Security (RLS) on all public banking tables
ALTER TABLE accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE ledger_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE transfers ENABLE ROW LEVEL SECURITY;
ALTER TABLE fx_quotes ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE refunds ENABLE ROW LEVEL SECURITY;
ALTER TABLE disputes ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_methods ENABLE ROW LEVEL SECURITY;
ALTER TABLE subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE billing_notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE gp_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE gp_dead_letter_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE api_idempotency_keys ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_logs ENABLE ROW LEVEL SECURITY;

-- Owner-scoped read policies for authenticated Supabase users (all mutations happen via FastAPI + service_role)
DROP POLICY IF EXISTS accounts_select_own ON accounts;
CREATE POLICY accounts_select_own ON accounts
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS ledger_entries_select_own ON ledger_entries;
CREATE POLICY ledger_entries_select_own ON ledger_entries
    FOR SELECT TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM accounts a
            WHERE a.id = ledger_entries.account_id
              AND a.user_id = auth.uid()
        )
    );

DROP POLICY IF EXISTS transfers_select_own ON transfers;
CREATE POLICY transfers_select_own ON transfers
    FOR SELECT TO authenticated
    USING (
        auth.uid() = user_id
        OR EXISTS (
            SELECT 1 FROM accounts a
            WHERE a.id IN (transfers.source_account_id, transfers.target_account_id)
              AND a.user_id = auth.uid()
        )
    );

DROP POLICY IF EXISTS fx_quotes_select_own ON fx_quotes;
CREATE POLICY fx_quotes_select_own ON fx_quotes
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS payments_select_own ON payments;
CREATE POLICY payments_select_own ON payments
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS refunds_select_own ON refunds;
CREATE POLICY refunds_select_own ON refunds
    FOR SELECT TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM payments p
            WHERE p.id = refunds.payment_id
              AND p.user_id = auth.uid()
        )
    );

DROP POLICY IF EXISTS disputes_select_own ON disputes;
CREATE POLICY disputes_select_own ON disputes
    FOR SELECT TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM payments p
            WHERE p.id = disputes.payment_id
              AND p.user_id = auth.uid()
        )
    );

DROP POLICY IF EXISTS payment_methods_select_own ON payment_methods;
CREATE POLICY payment_methods_select_own ON payment_methods
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS subscriptions_select_own ON subscriptions;
CREATE POLICY subscriptions_select_own ON subscriptions
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS invoices_select_own ON invoices;
CREATE POLICY invoices_select_own ON invoices
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS billing_notifications_select_own ON billing_notifications;
CREATE POLICY billing_notifications_select_own ON billing_notifications
    FOR SELECT TO authenticated
    USING (auth.uid() = user_id);

-- Explicit deny on internal webhook/idempotency/audit tables for anon & authenticated
DROP POLICY IF EXISTS gp_events_no_client_access ON gp_events;
CREATE POLICY gp_events_no_client_access ON gp_events
    FOR ALL TO authenticated, anon
    USING (false) WITH CHECK (false);

DROP POLICY IF EXISTS gp_dlq_no_client_access ON gp_dead_letter_events;
CREATE POLICY gp_dlq_no_client_access ON gp_dead_letter_events
    FOR ALL TO authenticated, anon
    USING (false) WITH CHECK (false);

DROP POLICY IF EXISTS api_idempotency_no_client_access ON api_idempotency_keys;
CREATE POLICY api_idempotency_no_client_access ON api_idempotency_keys
    FOR ALL TO authenticated, anon
    USING (false) WITH CHECK (false);

DROP POLICY IF EXISTS audit_logs_no_client_access ON audit_logs;
CREATE POLICY audit_logs_no_client_access ON audit_logs
    FOR ALL TO authenticated, anon
    USING (false) WITH CHECK (false);
