package com.usagewallet.wallet;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import com.usagewallet.IntegrationTest;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class WalletTest {

    static final String WALLETS = "/api/v1/wallets";

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void newWalletIsEmpty() {
        var created = api.post(WALLETS, null, Map.of("customerId", "acme-" + UUID.randomUUID()));
        assertThat(created.status()).isEqualTo(201);

        var wallet = api.get(WALLETS + "/" + created.body().get("id").asString());
        assertThat(wallet.status()).isEqualTo(200);
        assertThat(wallet.body()).isEqualTo(created.body());
        assertThat(wallet.body().get("balance").asLong()).isZero();
        assertThat(wallet.body().get("reserved").asLong()).isZero();
        assertThat(wallet.body().get("available").asLong()).isZero();
    }

    @Test
    void secondWalletForACustomerIsRejectedAndPointsToTheFirst() {
        var body = Map.of("customerId", "acme-" + UUID.randomUUID());
        String first = api.post(WALLETS, null, body).body().get("id").asString();

        var second = api.post(WALLETS, null, body);

        assertThat(second.status()).isEqualTo(409);
        assertThat(second.problem()).isEqualTo("urn:usage-wallet:wallet-exists");
        assertThat(second.body().get("walletId").asString()).isEqualTo(first);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"customerId\":\"  \"}", "{\"customerId\":\"a\\u0000b\"}", "not json" })
    void invalidCustomerIdIsRejected(String json) {
        assertInvalid(api.post(WALLETS, null, json));
    }

    @Test
    void unknownWalletIsNotFound() {
        String missing = UUID.randomUUID().toString();

        assertThat(api.get(WALLETS + "/" + missing).status()).isEqualTo(404);
        var topup = api.move(missing, "topups", newKey(), 5);
        assertThat(topup.status()).isEqualTo(404);
        assertThat(topup.problem()).isEqualTo("urn:usage-wallet:wallet-not-found");
        assertInvalid(api.get(WALLETS + "/not-a-uuid"));
    }

    @Test
    void topupAddsCreditsAndReturnsTheLedgerEntry() {
        String wallet = api.createWalletWith(100);

        var topup = api.move(wallet, "topups", newKey(), 50);

        assertThat(topup.status()).isEqualTo(201);
        assertThat(topup.body().get("type").asString()).isEqualTo("TOPUP");
        assertThat(topup.body().get("amount").asLong()).isEqualTo(50);
        assertThat(topup.body().get("balanceAfter").asLong()).isEqualTo(150);
        assertThat(topup.body().get("createdAt").asString()).endsWith("Z");
        assertThat(api.balance(wallet)).isEqualTo(150);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"amount\":0}", "{\"amount\":-5}", "{\"amount\":1.5}", "{\"amount\":1000000000001}" })
    void invalidAmountIsRejected(String json) {
        String wallet = api.createWalletWith(10);

        assertInvalid(api.post(WALLETS + "/" + wallet + "/topups", newKey(), json));

        assertThat(api.balance(wallet)).isEqualTo(10);
    }

    @Test
    void validationErrorNamesTheField() {
        var response = api.move(api.createWallet(), "topups", newKey(), -5);

        assertThat(response.body().get("errors").has("amount")).isTrue();
    }

    static void assertInvalid(WalletApi.Response response) {
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
    }
}
