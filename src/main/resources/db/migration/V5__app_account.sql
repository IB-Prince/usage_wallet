-- The account the app runs as. It can add to the ledger but not change it, and it cannot switch off a trigger.
-- Roles belong to the whole server, so it may already exist when a second database is set up.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'usage_wallet_app') THEN
        CREATE ROLE usage_wallet_app;
    END IF;
END;
$$;

ALTER ROLE usage_wallet_app LOGIN PASSWORD '${app_password}';

GRANT SELECT, INSERT, UPDATE ON wallet, reservation, idempotency_record TO usage_wallet_app;
GRANT SELECT, INSERT ON ledger_entry TO usage_wallet_app;
