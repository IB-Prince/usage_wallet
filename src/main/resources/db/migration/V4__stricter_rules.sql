-- The corrections of an entry may add up to its exact opposite, but not go further.
CREATE INDEX ledger_entry_corrections ON ledger_entry (corrects_entry_id) WHERE corrects_entry_id IS NOT NULL;

CREATE FUNCTION check_correction() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    original bigint;
    remaining numeric;
BEGIN
    -- Two corrections of one entry must be checked in turn.
    PERFORM 1 FROM wallet WHERE id = NEW.wallet_id FOR NO KEY UPDATE;
    SELECT amount INTO original FROM ledger_entry WHERE wallet_id = NEW.wallet_id AND id = NEW.corrects_entry_id;
    SELECT original + coalesce(sum(amount), 0) + NEW.amount INTO remaining
        FROM ledger_entry WHERE corrects_entry_id = NEW.corrects_entry_id;
    IF sign(NEW.amount) <> sign(original) AND sign(remaining) = -sign(original) THEN
        RAISE EXCEPTION 'violates rule "ledger_entry_correction_within_entry"' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_entry_correction_within_entry
    BEFORE INSERT ON ledger_entry
    FOR EACH ROW WHEN (NEW.corrects_entry_id IS NOT NULL) EXECUTE FUNCTION check_correction();

-- Checked at commit, because the balance and its ledger entry are written by two statements.
CREATE FUNCTION check_balance_matches_ledger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.balance = OLD.balance THEN
        RETURN NULL;
    END IF;
    IF (SELECT balance FROM wallet WHERE id = NEW.id) <> coalesce(
            (SELECT balance_after FROM ledger_entry WHERE wallet_id = NEW.id ORDER BY id DESC LIMIT 1), 0) THEN
        RAISE EXCEPTION 'violates rule "wallet_balance_matches_ledger"' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER wallet_balance_matches_ledger
    AFTER INSERT OR UPDATE OF balance ON wallet DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_balance_matches_ledger();

CREATE FUNCTION reject_closed_reservation_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'violates rule "reservation_closed_is_final"' USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER reservation_closed_is_final
    BEFORE UPDATE ON reservation
    FOR EACH ROW WHEN (OLD.status <> 'HELD' AND (OLD.status, OLD.amount, OLD.captured_amount, OLD.wallet_id)
        IS DISTINCT FROM (NEW.status, NEW.amount, NEW.captured_amount, NEW.wallet_id))
    EXECUTE FUNCTION reject_closed_reservation_change();
