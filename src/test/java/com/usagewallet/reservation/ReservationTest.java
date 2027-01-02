package com.usagewallet.reservation;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class ReservationTest {

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void reservingHoldsCreditsWithoutSpendingThem() {
        String wallet = api.createWalletWith(100);

        var reserved = api.move(wallet, "reservations", newKey(), 60);

        assertThat(reserved.status()).isEqualTo(201);
        assertThat(reserved.body().get("status").asString()).isEqualTo("HELD");
        assertThat(reserved.body().get("amount").asLong()).isEqualTo(60);
        assertThat(lifetime(reserved.body())).isEqualTo(Duration.ofMinutes(15));
        assertWallet(wallet, 100, 60);
        assertThat(api.move(wallet, "charges", newKey(), 41).status()).isEqualTo(409);
        assertThat(transactions(wallet)).hasSize(1);
    }

    @Test
    void callerCanChooseTheExpiry() {
        String wallet = api.createWalletWith(100);

        var reserved = reserve(wallet, Map.of("amount", 1, "expiresInSeconds", 86400));

        assertThat(lifetime(reserved.body())).isEqualTo(Duration.ofHours(24));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"amount\":0}", "{\"amount\":1,\"expiresInSeconds\":0}",
            "{\"amount\":1,\"expiresInSeconds\":86401}" })
    void invalidReservationIsRejected(String json) {
        String wallet = api.createWalletWith(100);

        assertThat(reserve(wallet, json).status()).isEqualTo(400);
        assertWallet(wallet, 100, 0);
    }

    /** A misspelled optional field must not silently fall back to the default. */
    @Test
    void unknownFieldIsRejectedByName() {
        String wallet = api.createWalletWith(100);

        var response = reserve(wallet, Map.of("amount", 5, "expiresInSecond", 86400));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("detail").asString()).contains("expiresInSecond");
        assertWallet(wallet, 100, 0);
    }

    @Test
    void cannotReserveMoreThanIsAvailable() throws Exception {
        String wallet = api.createWalletWith(100);

        var responses = Simultaneously.run(40, () -> api.move(wallet, "reservations", newKey(), 10));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(10);
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .hasSize(30)
                .allMatch(r -> r.problem().equals("urn:usage-wallet:insufficient-credits"));
        assertWallet(wallet, 100, 100);
    }

    @Test
    void captureChargesTheRealCostAndFreesTheRest() {
        String wallet = api.createWalletWith(100);
        String reservation = reserve(wallet, 60);

        var captured = capture(wallet, reservation, newKey(), 45);

        assertThat(captured.status()).isEqualTo(200);
        assertThat(captured.body().get("status").asString()).isEqualTo("CAPTURED");
        assertThat(captured.body().get("capturedAmount").asLong()).isEqualTo(45);
        assertWallet(wallet, 55, 0);
        JsonNode entry = transactions(wallet).get(0);
        assertThat(entry.get("type").asString()).isEqualTo("CAPTURE");
        assertThat(entry.get("amount").asLong()).isEqualTo(-45);
        assertThat(entry.get("balanceAfter").asLong()).isEqualTo(55);
        assertThat(entry.get("reservationId").asString()).isEqualTo(reservation);
    }

    @Test
    void wholeBalanceCanBeReservedAndCaptured() {
        String wallet = api.createWalletWith(100);

        assertThat(capture(wallet, reserve(wallet, 100), newKey(), 100).status()).isEqualTo(200);

        assertWallet(wallet, 0, 0);
    }

    @Test
    void capturingMoreThanWasReservedIsRejected() {
        String wallet = api.createWalletWith(100);
        String reservation = reserve(wallet, 60);

        var tooMuch = capture(wallet, reservation, newKey(), 61);

        assertThat(tooMuch.status()).isEqualTo(409);
        assertThat(tooMuch.problem()).isEqualTo("urn:usage-wallet:capture-exceeds-reservation");
        assertWallet(wallet, 100, 60);
        // The reservation is still open, so the caller can correct the amount.
        assertThat(capture(wallet, reservation, newKey(), 60).status()).isEqualTo(200);
    }

    @Test
    void releaseFreesTheCredits() {
        String wallet = api.createWalletWith(100);

        var released = release(wallet, reserve(wallet, 60), newKey());

        assertThat(released.status()).isEqualTo(200);
        assertThat(released.body().get("status").asString()).isEqualTo("RELEASED");
        assertWallet(wallet, 100, 0);
        assertThat(transactions(wallet)).hasSize(1);
    }

    @Test
    void closedReservationCannotBeUsedAgain() {
        String wallet = api.createWalletWith(100);
        String captured = reserve(wallet, 10);
        capture(wallet, captured, newKey(), 10);
        String released = reserve(wallet, 10);
        release(wallet, released, newKey());

        for (String reservation : new String[] { captured, released }) {
            for (var response : new WalletApi.Response[] {
                    capture(wallet, reservation, newKey(), 5), release(wallet, reservation, newKey()) }) {
                assertThat(response.status()).isEqualTo(409);
                assertThat(response.problem()).isEqualTo("urn:usage-wallet:reservation-closed");
            }
        }
        assertWallet(wallet, 90, 0);
    }

    @Test
    void repeatedRequestsHaveOneEffect() {
        String wallet = api.createWalletWith(100);
        String key = newKey();
        var reserved = api.move(wallet, "reservations", key, 60);
        assertThat(api.move(wallet, "reservations", key, 60)).isEqualTo(reserved);
        assertWallet(wallet, 100, 60);
        String reservation = reserved.body().get("id").asString();

        String captureKey = newKey();
        var captured = capture(wallet, reservation, captureKey, 45);
        assertThat(captured.status()).isEqualTo(200);
        assertThat(capture(wallet, reservation, captureKey, 45)).isEqualTo(captured);
        assertWallet(wallet, 55, 0);

        String releaseKey = newKey();
        String second = reserve(wallet, 20);
        var released = release(wallet, second, releaseKey);
        assertThat(release(wallet, second, releaseKey)).isEqualTo(released);
        // The key belongs to that reservation only.
        assertThat(release(wallet, reserve(wallet, 20), releaseKey).status()).isEqualTo(422);
    }

    @Test
    void reservationBelongsToOneWallet() {
        String wallet = api.createWalletWith(100);
        String reservation = reserve(wallet, 60);
        String other = api.createWalletWith(100);

        var captured = capture(other, reservation, newKey(), 5);

        assertThat(captured.status()).isEqualTo(404);
        assertThat(captured.problem()).isEqualTo("urn:usage-wallet:reservation-not-found");
        assertThat(release(other, reservation, newKey()).status()).isEqualTo(404);
        assertWallet(wallet, 100, 60);
        assertWallet(other, 100, 0);
    }

    @Test
    void onlyOneOfManySimultaneousCapturesAndReleasesWins() throws Exception {
        for (int round = 0; round < 10; round++) {
            String wallet = api.createWalletWith(100);
            String reservation = reserve(wallet, 60);
            var turn = new AtomicInteger();

            var responses = Simultaneously.run(20, () -> turn.getAndIncrement() % 2 == 0
                    ? capture(wallet, reservation, newKey(), 45)
                    : release(wallet, reservation, newKey()));

            assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(1);
            assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(19);
            var winner = responses.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
            boolean captured = winner.body().get("status").asString().equals("CAPTURED");
            assertWallet(wallet, captured ? 55 : 100, 0);
        }
    }

    private WalletApi.Response reserve(String wallet, Object body) {
        return api.post("/api/v1/wallets/" + wallet + "/reservations", newKey(), body);
    }

    private String reserve(String wallet, long amount) {
        return reserve(wallet, Map.of("amount", amount)).body().get("id").asString();
    }

    private WalletApi.Response capture(String wallet, String reservation, String key, long amount) {
        return api.move(wallet, "reservations/" + reservation + "/capture", key, amount);
    }

    private WalletApi.Response release(String wallet, String reservation, String key) {
        return api.post("/api/v1/wallets/" + wallet + "/reservations/" + reservation + "/release", key, "");
    }

    private JsonNode transactions(String wallet) {
        return api.get("/api/v1/wallets/" + wallet + "/transactions").body().get("items");
    }

    private void assertWallet(String wallet, long balance, long reserved) {
        JsonNode body = api.get("/api/v1/wallets/" + wallet).body();
        assertThat(body.get("balance").asLong()).isEqualTo(balance);
        assertThat(body.get("reserved").asLong()).isEqualTo(reserved);
        assertThat(body.get("available").asLong()).isEqualTo(balance - reserved);
    }

    private static Duration lifetime(JsonNode reservation) {
        return Duration.between(Instant.parse(reservation.get("createdAt").asString()),
                Instant.parse(reservation.get("expiresAt").asString()));
    }
}
