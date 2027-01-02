package com.usagewallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The database must refuse bad data even if the Java code is wrong. */
@IntegrationTest
class SchemaTest {

    /** The owner, because the rules must hold even for an account that has every permission. */
    JdbcClient db;

    UUID wallet;

    @BeforeEach
    void createWallet(@Autowired PostgreSQLContainer postgres) {
        db = JdbcClient.create(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        wallet = newWallet();
    }

    @Test
    void balanceCannotGoBelowZero() {
        assertViolates("wallet_balance_covers_reserved", () -> run("UPDATE wallet SET balance = -1 WHERE id = ?", wallet));
    }

    @Test
    void reservedCannotExceedBalance() {
        assertViolates("wallet_balance_covers_reserved",
                () -> run("UPDATE wallet SET balance = 10, reserved = 11 WHERE id = ?", wallet));
    }

    @Test
    void reservedCannotGoBelowZero() {
        assertViolates("wallet_reserved_not_negative", () -> run("UPDATE wallet SET reserved = -1 WHERE id = ?", wallet));
    }

    @Test
    void customerHasOnlyOneWallet() {
        assertViolates("wallet_customer_id_key", () -> run(
                "INSERT INTO wallet (id, customer_id) SELECT ?, customer_id FROM wallet WHERE id = ?",
                UUID.randomUUID(), wallet));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ledger_entry SET amount = 999",
            "DELETE FROM ledger_entry",
            "TRUNCATE ledger_entry" })
    void ledgerIsAppendOnly(String sql) {
        long entry = insertEntry("TOPUP", 100);

        assertThatThrownBy(() -> run(sql)).hasStackTraceContaining("ledger_entry is append-only");

        assertThat(db.sql("SELECT amount FROM ledger_entry WHERE id = ?").param(entry).query(Long.class).single())
                .isEqualTo(100);
    }

    @ParameterizedTest
    @CsvSource({ "TOPUP,-1", "TOPUP,0", "CHARGE,1", "CHARGE,0" })
    void ledgerAmountSignMustMatchType(String type, long amount) {
        assertViolates("ledger_entry_amount_matches_type", () -> insertEntry(type, amount));
    }

    @Test
    void adjustmentNeedsAReason() {
        assertViolates("ledger_entry_adjustment_has_reason", () -> insertEntry("ADJUSTMENT", 5));
    }

    @Test
    void correctionMustPointToAnEntryOfTheSameWallet() {
        long entry = insertEntry("TOPUP", 100);
        UUID otherWallet = newWallet();

        assertViolates("ledger_entry_corrects_same_wallet", () -> run("""
                INSERT INTO ledger_entry (wallet_id, type, amount, balance_after, reason, corrects_entry_id)
                VALUES (?, 'ADJUSTMENT', 5, 5, 'typo', ?)""", otherWallet, entry));
    }

    @Test
    void correctionsCannotReverseAnEntryMoreThanOnce() {
        long entry = insertEntry("TOPUP", 100);
        String sql = """
                INSERT INTO ledger_entry (wallet_id, type, amount, balance_after, reason, corrects_entry_id)
                VALUES (?, 'ADJUSTMENT', ?, 0, 'typo', ?)""";
        run(sql, wallet, -60, entry);

        assertViolates("ledger_entry_correction_within_entry", () -> run(sql, wallet, -41, entry));
        run(sql, wallet, -40, entry);
        run(sql, wallet, 5, entry);
    }

    @Test
    void balanceCannotChangeWithoutALedgerEntry() {
        assertViolates("wallet_balance_matches_ledger", () -> run("UPDATE wallet SET balance = 5 WHERE id = ?", wallet));
        assertViolates("wallet_balance_matches_ledger", () -> run(
                "INSERT INTO wallet (id, customer_id, balance) VALUES (?, ?, 5)", UUID.randomUUID(), "rich-" + wallet));
    }

    @Test
    void closedReservationCannotChangeItsOutcome() {
        UUID reservation = insertReservation(wallet);
        run("UPDATE reservation SET status = 'RELEASED' WHERE id = ?", reservation);

        for (String change : new String[] { "status = 'HELD'", "status = 'CAPTURED', captured_amount = 1", "amount = 51" }) {
            assertViolates("reservation_closed_is_final",
                    () -> run("UPDATE reservation SET " + change + " WHERE id = ?", reservation));
        }
    }

    @Test
    void stripeSessionIsCreditedOnce() {
        String session = "cs_test_" + UUID.randomUUID();
        insertStripeTopup(session);

        assertViolates("ledger_entry_stripe_session_id_key", () -> insertStripeTopup(session));
    }

    @Test
    void reservationIsCapturedOnce() {
        UUID reservation = insertReservation(wallet);
        insertCapture(wallet, reservation);

        assertViolates("ledger_entry_reservation_id_key", () -> insertCapture(wallet, reservation));
    }

    @Test
    void captureMustUseAReservationOfTheSameWallet() {
        UUID reservation = insertReservation(newWallet());

        assertViolates("ledger_entry_reservation_same_wallet", () -> insertCapture(wallet, reservation));
    }

    @Test
    void captureCannotExceedReservation() {
        UUID reservation = insertReservation(wallet);

        assertViolates("reservation_capture_within_amount", () -> run(
                "UPDATE reservation SET status = 'CAPTURED', captured_amount = 51 WHERE id = ?", reservation));
    }

    @Test
    void onlyCapturedReservationsHaveACapturedAmount() {
        UUID reservation = insertReservation(wallet);

        assertViolates("reservation_captured_amount_matches_status", () -> run(
                "UPDATE reservation SET status = 'CAPTURED' WHERE id = ?", reservation));
        assertViolates("reservation_captured_amount_matches_status", () -> run(
                "UPDATE reservation SET status = 'RELEASED', captured_amount = 1 WHERE id = ?", reservation));
    }

    @Test
    void idempotencyKeyIsUniquePerWallet() {
        String sql = "INSERT INTO idempotency_record (wallet_id, idempotency_key, request_hash) VALUES (?, 'k1', 'h')";
        run(sql, wallet);
        run(sql, newWallet());

        assertViolates("idempotency_record_pkey", () -> run(sql, wallet));
    }

    /** SQL injection or a leaked app password must not be enough to rewrite history. */
    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ledger_entry SET amount = 999",
            "DELETE FROM ledger_entry",
            "TRUNCATE ledger_entry",
            "DELETE FROM wallet",
            "ALTER TABLE ledger_entry DISABLE TRIGGER ALL",
            "SET session_replication_role = replica",
            "SELECT * FROM flyway_schema_history" })
    void appAccountCannotBypassTheRules(String sql, @Autowired JdbcClient app) {
        assertThatThrownBy(() -> app.sql(sql).update())
                .hasStackTraceContaining(sql.startsWith("ALTER") ? "must be owner" : "permission denied");
    }

    private static void assertViolates(String constraint, ThrowingCallable action) {
        assertThatThrownBy(action).hasStackTraceContaining("\"" + constraint + "\"");
    }

    private void run(String sql, Object... params) {
        db.sql(sql).params(params).update();
    }

    private UUID newWallet() {
        UUID id = UUID.randomUUID();
        run("INSERT INTO wallet (id, customer_id) VALUES (?, ?)", id, "customer-" + id);
        return id;
    }

    private long insertEntry(String type, long amount) {
        return db.sql("INSERT INTO ledger_entry (wallet_id, type, amount, balance_after) VALUES (?, ?, ?, 100) RETURNING id")
                .params(wallet, type, amount).query(Long.class).single();
    }

    private void insertStripeTopup(String session) {
        run("INSERT INTO ledger_entry (wallet_id, type, amount, balance_after, stripe_session_id) VALUES (?, 'TOPUP', 1, 1, ?)",
                wallet, session);
    }

    private UUID insertReservation(UUID walletId) {
        UUID id = UUID.randomUUID();
        run("INSERT INTO reservation (id, wallet_id, amount, expires_at) VALUES (?, ?, 50, now() + interval '15 minutes')",
                id, walletId);
        return id;
    }

    private void insertCapture(UUID walletId, UUID reservation) {
        run("INSERT INTO ledger_entry (wallet_id, type, amount, balance_after, reservation_id) VALUES (?, 'CAPTURE', -1, 0, ?)",
                walletId, reservation);
    }
}
