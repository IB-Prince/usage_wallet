-- The unique ledger_entry.stripe_session_id already credits each payment once, whatever event reports it.
DROP TABLE stripe_event;
