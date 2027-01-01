CREATE TABLE wallet (
    id          uuid        PRIMARY KEY,
    customer_id text        NOT NULL UNIQUE CHECK (length(customer_id) BETWEEN 1 AND 255),
    balance     bigint      NOT NULL DEFAULT 0,
    reserved    bigint      NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT wallet_reserved_not_negative CHECK (reserved >= 0),
    -- With the rule above, this also keeps the balance at or above zero.
    CONSTRAINT wallet_balance_covers_reserved CHECK (balance >= reserved)
);

CREATE TABLE reservation (
    id              uuid        PRIMARY KEY,
    wallet_id       uuid        NOT NULL REFERENCES wallet (id),
    amount          bigint      NOT NULL CHECK (amount > 0),
    captured_amount bigint,
    status          text        NOT NULL DEFAULT 'HELD'
                                CHECK (status IN ('HELD', 'CAPTURED', 'RELEASED', 'EXPIRED')),
    expires_at      timestamptz NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (wallet_id, id),
    CONSTRAINT reservation_capture_within_amount CHECK (captured_amount BETWEEN 1 AND amount),
    CONSTRAINT reservation_captured_amount_matches_status
        CHECK ((status = 'CAPTURED') = (captured_amount IS NOT NULL))
);

CREATE INDEX reservation_held_expiry ON reservation (expires_at) WHERE status = 'HELD';

CREATE TABLE ledger_entry (
    id                bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    wallet_id         uuid        NOT NULL REFERENCES wallet (id),
    type              text        NOT NULL,
    amount            bigint      NOT NULL,
    balance_after     bigint      NOT NULL CHECK (balance_after >= 0),
    reservation_id    uuid        UNIQUE,
    stripe_session_id text        UNIQUE,
    corrects_entry_id bigint,
    reason            text,
    created_at        timestamptz NOT NULL DEFAULT now(),
    -- Also the index behind the paginated history.
    UNIQUE (wallet_id, id),
    CONSTRAINT ledger_entry_amount_matches_type CHECK (
        (type = 'TOPUP' AND amount > 0)
        OR (type IN ('CHARGE', 'CAPTURE') AND amount < 0)
        OR (type = 'ADJUSTMENT' AND amount <> 0)),
    CONSTRAINT ledger_entry_capture_has_reservation CHECK ((type = 'CAPTURE') = (reservation_id IS NOT NULL)),
    CONSTRAINT ledger_entry_stripe_is_topup CHECK (stripe_session_id IS NULL OR type = 'TOPUP'),
    CONSTRAINT ledger_entry_correction_is_adjustment CHECK (corrects_entry_id IS NULL OR type = 'ADJUSTMENT'),
    CONSTRAINT ledger_entry_adjustment_has_reason CHECK (type <> 'ADJUSTMENT' OR length(trim(coalesce(reason, ''))) > 0),
    CONSTRAINT ledger_entry_reservation_same_wallet
        FOREIGN KEY (wallet_id, reservation_id) REFERENCES reservation (wallet_id, id),
    CONSTRAINT ledger_entry_corrects_same_wallet
        FOREIGN KEY (wallet_id, corrects_entry_id) REFERENCES ledger_entry (wallet_id, id)
);

CREATE FUNCTION reject_ledger_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entry is append-only: % is not allowed', TG_OP;
END;
$$;

CREATE TRIGGER ledger_entry_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_entry
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_change();

-- The response is filled in by the same transaction that claims the key.
CREATE TABLE idempotency_record (
    wallet_id       uuid        NOT NULL REFERENCES wallet (id),
    idempotency_key text        NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 255),
    request_hash    text        NOT NULL,
    response_status integer,
    response_body   text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (wallet_id, idempotency_key)
);

CREATE TABLE stripe_event (
    event_id    text        PRIMARY KEY,
    type        text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);
