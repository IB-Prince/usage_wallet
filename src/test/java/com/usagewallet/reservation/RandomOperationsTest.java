package com.usagewallet.reservation;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Whatever happens, and in whatever order, the books must add up. */
@IntegrationTest
class RandomOperationsTest {

    static final int ROUNDS = 10;
    static final int WORKERS = 16;
    static final int OPERATIONS_PER_WORKER = 10;

    @Autowired
    ReservationExpiry expiry;

    @Autowired
    JdbcClient db;

    @Test
    void balanceAlwaysEqualsTheSumOfTheLedger(@Autowired RestTestClient http) throws Exception {
        long seed = System.nanoTime();
        var api = new WalletApi(http);
        List<String> wallets = List.of(api.createWalletWith(200), api.createWalletWith(200));
        // wallet id, reservation id
        var open = new ConcurrentLinkedQueue<String[]>();
        var statuses = new ConcurrentLinkedQueue<Integer>();

        for (int round = 0; round < ROUNDS; round++) {
            var worker = new AtomicInteger(round * WORKERS);
            Simultaneously.run(WORKERS, () -> {
                var random = new Random(seed + worker.getAndIncrement());
                for (int i = 0; i < OPERATIONS_PER_WORKER; i++) {
                    statuses.add(randomOperation(api, random, wallets.get(random.nextInt(2)), open));
                }
                return null;
            });
            for (String wallet : wallets) {
                assertBooksAddUp(wallet, "round " + round + ", seed " + seed);
            }
        }

        // No server errors, and both outcomes really happened.
        assertThat(new TreeSet<>(statuses)).as("seed " + seed).isEqualTo(Set.of(200, 201, 409));
        assertThat(strings("SELECT DISTINCT type FROM ledger_entry WHERE wallet_id IN (?, ?)", wallets))
                .containsExactlyInAnyOrder("TOPUP", "CHARGE", "CAPTURE", "ADJUSTMENT");
        assertThat(strings("SELECT DISTINCT status FROM reservation WHERE wallet_id IN (?, ?)", wallets))
                .contains("CAPTURED", "RELEASED", "EXPIRED");
    }

    private int randomOperation(WalletApi api, Random random, String wallet, ConcurrentLinkedQueue<String[]> open) {
        long amount = 1 + random.nextInt(40);
        String key = newKey();
        switch (random.nextInt(8)) {
            case 0 -> {
                return api.move(wallet, "topups", key, amount).status();
            }
            case 1, 2 -> {
                // Every charge is sent twice with the same key.
                api.move(wallet, "charges", key, amount);
                return api.move(wallet, "charges", key, amount).status();
            }
            case 3 -> {
                long signed = random.nextBoolean() ? amount : -amount;
                return api.post("/api/v1/wallets/" + wallet + "/adjustments", key,
                        Map.of("amount", signed, "reason", "random")).status();
            }
            case 4, 5 -> {
                var reserved = api.move(wallet, "reservations", key, amount);
                if (reserved.status() == 201) {
                    String[] reservation = { wallet, reserved.body().get("id").asString() };
                    open.add(reservation);
                    // Listed twice, so two workers sometimes fight over it.
                    open.add(reservation);
                }
                return reserved.status();
            }
            default -> {
                String[] reservation = open.poll();
                if (reservation == null) {
                    return 200;
                }
                String path = "reservations/" + reservation[1];
                return switch (random.nextInt(3)) {
                    case 0 -> api.move(reservation[0], path + "/capture", key, amount).status();
                    case 1 -> api.post("/api/v1/wallets/" + reservation[0] + "/" + path + "/release", key, "").status();
                    default -> {
                        ReservationExpiryTest.makeOverdue(db, reservation[1]);
                        expiry.expireOverdue();
                        yield 200;
                    }
                };
            }
        }
    }

    private void assertBooksAddUp(String wallet, String description) {
        UUID id = UUID.fromString(wallet);
        Map<String, Object> books = db.sql("""
                SELECT balance, reserved,
                    (SELECT sum(amount) FROM ledger_entry WHERE wallet_id = w.id)::bigint AS ledger_sum,
                    (SELECT balance_after FROM ledger_entry WHERE wallet_id = w.id ORDER BY id DESC LIMIT 1) AS last_balance,
                    (SELECT coalesce(sum(amount), 0) FROM reservation WHERE wallet_id = w.id AND status = 'HELD')::bigint AS held
                FROM wallet w WHERE id = ?""").param(id).query().singleRow();
        assertThat(books.get("ledger_sum")).as(description).isEqualTo(books.get("balance"));
        assertThat(books.get("last_balance")).as(description).isEqualTo(books.get("balance"));
        assertThat(books.get("held")).as(description).isEqualTo(books.get("reserved"));

        // Every entry's balance_after must match the running total up to that entry.
        long wrong = db.sql("""
                SELECT count(*) FROM (
                    SELECT balance_after, sum(amount) OVER (ORDER BY id) AS running
                    FROM ledger_entry WHERE wallet_id = ?) entries
                WHERE balance_after <> running""").param(id).query(Long.class).single();
        assertThat(wrong).as(description).isZero();
    }

    private List<String> strings(String sql, List<String> wallets) {
        return db.sql(sql).params(wallets.stream().map(UUID::fromString).toList()).query(String.class).list();
    }
}
