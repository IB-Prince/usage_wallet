package com.usagewallet.reservation;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class ReservationExpiryTest {

    @Autowired
    ReservationExpiry expiry;

    @Autowired
    JdbcClient db;

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void overdueReservationExpiresAndFreesItsCredits() {
        String wallet = api.createWalletWith(100);
        String overdue = reserve(wallet, 60);
        String current = reserve(wallet, 30);
        makeOverdue(db, overdue);

        expiry.expireOverdue();
        expiry.expireOverdue();

        assertThat(status(overdue)).isEqualTo("EXPIRED");
        assertThat(status(current)).isEqualTo("HELD");
        assertWallet(wallet, 100, 30);
    }

    /** Nothing here calls the job, so this also proves that the schedule works. */
    @Test
    void expiredHoldSoonStopsBlockingCharges() throws Exception {
        String wallet = api.createWalletWith(100);
        api.post("/api/v1/wallets/" + wallet + "/reservations", newKey(), Map.of("amount", 100, "expiresInSeconds", 1));
        assertThat(api.move(wallet, "charges", newKey(), 1).status()).isEqualTo(409);

        Thread.sleep(4_000);

        assertThat(api.move(wallet, "charges", newKey(), 1).status()).isEqualTo(201);
    }

    @Test
    void oneFailingReservationDoesNotStopTheOthers() {
        String broken = api.createWalletWith(100);
        String failing = reserve(broken, 60);
        String healthy = api.createWalletWith(100);
        String next = reserve(healthy, 60);
        // Breaks the books on purpose: freeing these credits now violates a check constraint.
        setReserved(broken, 0);
        makeOverdue(db, failing);
        makeOverdue(db, next);

        expiry.expireOverdue();

        assertThat(status(failing)).isEqualTo("HELD");
        assertThat(status(next)).isEqualTo("EXPIRED");
        assertWallet(healthy, 100, 0);

        // It is tried again on a later run.
        setReserved(broken, 60);
        expiry.expireOverdue();
        assertThat(status(failing)).isEqualTo("EXPIRED");
    }

    @Test
    void overdueReservationCannotBeCaptured() {
        String wallet = api.createWalletWith(100);
        String reservation = reserve(wallet, 60);
        makeOverdue(db, reservation);

        // True whether or not the expiry job has run yet.
        var captured = api.move(wallet, "reservations/" + reservation + "/capture", newKey(), 60);

        assertThat(captured.status()).isEqualTo(409);
        assertThat(captured.problem()).isEqualTo("urn:usage-wallet:reservation-closed");
        assertThat(api.balance(wallet)).isEqualTo(100);
    }

    @Test
    void expiryRacingReleaseFreesCreditsOnce() throws Exception {
        for (int round = 0; round < 10; round++) {
            String wallet = api.createWalletWith(100);
            String kept = reserve(wallet, 30);
            String reservation = reserve(wallet, 60);
            makeOverdue(db, reservation);
            var turn = new AtomicInteger();

            Simultaneously.run(10, () -> {
                if (turn.getAndIncrement() % 2 == 0) {
                    expiry.expireOverdue();
                } else {
                    api.post("/api/v1/wallets/" + wallet + "/reservations/" + reservation + "/release", newKey(), "");
                }
                return null;
            });

            assertThat(status(reservation)).isIn("EXPIRED", "RELEASED");
            assertThat(status(kept)).isEqualTo("HELD");
            assertWallet(wallet, 100, 30);
        }
    }

    @Test
    void expiryRunsEverySecond(@Autowired ScheduledTaskHolder scheduler) {
        assertThat(scheduler.getScheduledTasks())
                .filteredOn(task -> task.toString().contains("ReservationExpiry"))
                .singleElement()
                .satisfies(task -> assertThat(((FixedDelayTask) task.getTask()).getIntervalDuration())
                        .isEqualTo(Duration.ofSeconds(1)));
    }

    private void setReserved(String wallet, long reserved) {
        db.sql("UPDATE wallet SET reserved = ? WHERE id = ?").params(reserved, UUID.fromString(wallet)).update();
    }

    static void makeOverdue(JdbcClient db, String reservation) {
        db.sql("UPDATE reservation SET expires_at = now() - interval '1 second' WHERE id = ?")
                .param(UUID.fromString(reservation)).update();
    }

    private String reserve(String wallet, long amount) {
        return api.move(wallet, "reservations", newKey(), amount).body().get("id").asString();
    }

    private String status(String reservation) {
        return db.sql("SELECT status FROM reservation WHERE id = ?")
                .param(UUID.fromString(reservation)).query(String.class).single();
    }

    private void assertWallet(String wallet, long balance, long reserved) {
        var body = api.get("/api/v1/wallets/" + wallet).body();
        assertThat(body.get("balance").asLong()).isEqualTo(balance);
        assertThat(body.get("reserved").asLong()).isEqualTo(reserved);
    }
}
