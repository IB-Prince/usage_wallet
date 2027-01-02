package com.usagewallet.wallet;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

/** Corrections and the transaction history. */
@IntegrationTest
class LedgerTest {

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void correctionIsANewEntryAndTheOriginalStays() {
        String wallet = api.createWalletWith(100);
        long charge = api.move(wallet, "charges", newKey(), 30).body().get("id").asLong();

        var correction = adjust(wallet, Map.of("amount", 30, "reason", "Charged twice", "correctsEntryId", charge));

        assertThat(correction.status()).isEqualTo(201);
        assertThat(correction.body().get("type").asString()).isEqualTo("ADJUSTMENT");
        assertThat(correction.body().get("correctsEntryId").asLong()).isEqualTo(charge);
        assertThat(correction.body().get("reason").asString()).isEqualTo("Charged twice");
        assertThat(api.balance(wallet)).isEqualTo(100);
        assertThat(amounts(history(wallet, ""))).containsExactly(30L, -30L, 100L);
    }

    @Test
    void negativeAdjustmentCannotGoBelowZero() {
        String wallet = api.createWalletWith(10);

        var tooMuch = adjust(wallet, Map.of("amount", -11, "reason", "Refunded"));
        assertThat(tooMuch.status()).isEqualTo(409);
        assertThat(tooMuch.problem()).isEqualTo("urn:usage-wallet:insufficient-credits");

        assertThat(adjust(wallet, Map.of("amount", -10, "reason", "Refunded")).status()).isEqualTo(201);
        assertThat(api.balance(wallet)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"amount\":5}",
            "{\"amount\":5,\"reason\":\" \"}",
            "{\"amount\":0,\"reason\":\"x\"}",
            "{\"reason\":\"x\"}",
            "{\"amount\":-1000000000001,\"reason\":\"x\"}" })
    void invalidAdjustmentIsRejected(String json) {
        String wallet = api.createWalletWith(10);

        WalletTest.assertInvalid(adjust(wallet, json));

        assertThat(api.balance(wallet)).isEqualTo(10);
    }

    @Test
    void correctionsCannotReverseAnEntryMoreThanOnce() {
        String wallet = api.createWalletWith(100);
        long charge = api.move(wallet, "charges", newKey(), 30).body().get("id").asLong();

        assertThat(correct(wallet, charge, 10).status()).isEqualTo(201);
        var tooMuch = correct(wallet, charge, 21);
        assertThat(tooMuch.status()).isEqualTo(409);
        assertThat(tooMuch.problem()).isEqualTo("urn:usage-wallet:correction-exceeds-entry");
        assertThat(correct(wallet, charge, 20).status()).isEqualTo(201);
        assertThat(correct(wallet, charge, 1).status()).isEqualTo(409);
        assertThat(api.balance(wallet)).isEqualTo(100);

        // Charging more, because the first charge was too low, is still possible.
        assertThat(correct(wallet, charge, -5).status()).isEqualTo(201);
        assertThat(api.balance(wallet)).isEqualTo(95);
    }

    @Test
    void ofManySimultaneousRefundsOfOneChargeOnlyOneSucceeds() throws Exception {
        String wallet = api.createWalletWith(100);
        long charge = api.move(wallet, "charges", newKey(), 30).body().get("id").asLong();

        var responses = Simultaneously.run(20, () -> correct(wallet, charge, 30));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(19);
        assertThat(api.balance(wallet)).isEqualTo(100);
    }

    @Test
    void correctionOfAnotherWalletsEntryIsRejected() {
        String other = api.createWalletWith(10);
        long otherEntry = history(other, "").get("items").get(0).get("id").asLong();
        String wallet = api.createWalletWith(10);

        WalletTest.assertInvalid(adjust(wallet, Map.of("amount", 5, "reason", "x", "correctsEntryId", otherEntry)));

        assertThat(api.balance(wallet)).isEqualTo(10);
    }

    @Test
    void historyIsNewestFirstAndPagesWithoutGapsOrRepeats() {
        String wallet = api.createWallet();
        api.createWalletWith(999);
        for (int amount = 1; amount <= 5; amount++) {
            api.move(wallet, "topups", newKey(), amount);
        }

        var first = history(wallet, "?limit=2");
        // An entry added while someone is paging must not shift the next page.
        api.move(wallet, "topups", newKey(), 6);
        var second = history(wallet, "?limit=2&before=" + first.get("nextBefore").asLong());
        var third = history(wallet, "?limit=2&before=" + second.get("nextBefore").asLong());

        assertThat(amounts(first)).containsExactly(5L, 4L);
        assertThat(amounts(second)).containsExactly(3L, 2L);
        assertThat(amounts(third)).containsExactly(1L);
        assertThat(third.get("nextBefore").isNull()).isTrue();
    }

    @Test
    void lastFullPageHasNoNextPage() {
        String wallet = api.createWalletWith(1);

        assertThat(history(wallet, "?limit=1").get("nextBefore").isNull()).isTrue();
        assertThat(history(api.createWallet(), "").get("items").isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = { "?limit=0", "?limit=101", "?before=0", "?limit=abc" })
    void invalidPageIsRejected(String query) {
        WalletTest.assertInvalid(api.get(path(api.createWallet()) + "/transactions" + query));
    }

    @Test
    void historyOfUnknownWalletIsNotFound() {
        assertThat(api.get(path(newKey()) + "/transactions").status()).isEqualTo(404);
    }

    private WalletApi.Response correct(String wallet, long entry, long amount) {
        return adjust(wallet, Map.of("amount", amount, "reason", "Correction", "correctsEntryId", entry));
    }

    private WalletApi.Response adjust(String wallet, Object body) {
        return api.post(path(wallet) + "/adjustments", newKey(), body);
    }

    private JsonNode history(String wallet, String query) {
        var response = api.get(path(wallet) + "/transactions" + query);
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    private static List<Long> amounts(JsonNode page) {
        List<Long> amounts = new ArrayList<>();
        page.get("items").forEach(item -> amounts.add(item.get("amount").asLong()));
        return amounts;
    }

    private static String path(String wallet) {
        return "/api/v1/wallets/" + wallet;
    }
}
