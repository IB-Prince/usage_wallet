package com.usagewallet.error;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class ErrorTest {

    @Autowired
    RestTestClient http;

    @Autowired
    JdbcClient db;

    WalletApi api;

    @BeforeEach
    void setUp() {
        api = new WalletApi(http);
    }

    @Test
    void stuckWalletFailsFastAndDoesNotBlockOthers(@Autowired PlatformTransactionManager transactions) throws Exception {
        String stuck = api.createWalletWith(100);
        String other = api.createWalletWith(100);
        String key = newKey();
        var locked = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            db.sql("UPDATE wallet SET balance = balance WHERE id = ?").param(UUID.fromString(stuck)).update();
            locked.countDown();
            await(finish);
        }));
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            // More requests than the pool has connections.
            var charges = CompletableFuture.supplyAsync(() -> charge(stuck, 20));
            Thread.sleep(500);

            long start = System.nanoTime();
            assertThat(api.get("/api/v1/wallets/" + other).status()).isEqualTo(200);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));

            assertThat(charges.get(20, TimeUnit.SECONDS)).allSatisfy(response -> {
                assertThat(response.status()).isEqualTo(503);
                assertThat(response.problem()).isEqualTo("urn:usage-wallet:busy");
            });
            assertThat(api.move(stuck, "charges", key, 1).status()).isEqualTo(503);
        } finally {
            finish.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
        // Nothing was saved, so the same key works once the wallet is free.
        assertThat(api.move(stuck, "charges", key, 1).status()).isEqualTo(201);
        assertThat(api.balance(stuck)).isEqualTo(99);
    }

    @Test
    void unexpectedErrorIsAProblemWithoutInternals() {
        String wallet = api.createWalletWith(100);
        String reservation = api.move(wallet, "reservations", newKey(), 60).body().get("id").asString();
        // Breaks the books on purpose: releasing now violates a check constraint.
        db.sql("UPDATE wallet SET reserved = 0 WHERE id = ?").param(UUID.fromString(wallet)).update();

        var failed = api.post("/api/v1/wallets/" + wallet + "/reservations/" + reservation + "/release", newKey(), "");

        db.sql("UPDATE wallet SET reserved = 60 WHERE id = ?").param(UUID.fromString(wallet)).update();
        assertProblem(failed, 500, "internal-error");
        assertThat(failed.body().toString()).doesNotContain("wallet_reserved_not_negative", "Exception");
    }

    @Test
    void everyErrorHasAStableType() {
        String wallet = api.createWallet();

        assertProblem(api.move(wallet, "charges", newKey(), -5), 400, "invalid-request");
        assertProblem(api.move(wallet, "charges", null, 5), 400, "invalid-request");
        assertProblem(api.post("/api/v1/wallets", null, "not json"), 400, "invalid-request");
        assertProblem(api.get("/api/v1/wallets/not-a-uuid"), 400, "invalid-request");
        assertProblem(api.get("/api/v1/nope"), 404, "not-found");
        assertProblem(api.get("/api/v1/wallets/" + wallet + "/charges"), 405, "method-not-allowed");
    }

    @Test
    void securityErrorsHaveAStableType() {
        http.get().uri("/api/v1/nope").exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.type").isEqualTo("urn:usage-wallet:unauthorized");
        http.post().uri("/api/v1/wallets/" + newKey() + "/topups")
                .headers(h -> h.setBasicAuth("service", IntegrationTest.SERVICE_PASSWORD)).exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.type").isEqualTo("urn:usage-wallet:forbidden");
    }

    private List<WalletApi.Response> charge(String wallet, int times) {
        try {
            return Simultaneously.run(times, () -> api.move(wallet, "charges", newKey(), 1));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertProblem(WalletApi.Response response, int status, String type) {
        assertThat(response.status()).isEqualTo(status);
        assertThat(response.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.problem()).isEqualTo("urn:usage-wallet:" + type);
    }
}
