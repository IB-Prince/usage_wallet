package com.usagewallet.wallet;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class ChargeTest {

    @Autowired
    JdbcClient db;

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void chargeTakesCredits() {
        String wallet = api.createWalletWith(100);

        var charge = api.move(wallet, "charges", newKey(), 30);

        assertThat(charge.status()).isEqualTo(201);
        assertThat(charge.body().get("type").asString()).isEqualTo("CHARGE");
        assertThat(charge.body().get("amount").asLong()).isEqualTo(-30);
        assertThat(charge.body().get("balanceAfter").asLong()).isEqualTo(70);
        assertThat(api.balance(wallet)).isEqualTo(70);
    }

    @Test
    void of200SimultaneousChargesOn100CreditsExactly100Succeed() throws Exception {
        String wallet = api.createWalletWith(100);

        var responses = Simultaneously.run(200, () -> api.move(wallet, "charges", newKey(), 1));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(100);
        assertThat(responses).filteredOn(r -> r.status() == 409)
                .hasSize(100)
                .allMatch(r -> r.problem().equals("urn:usage-wallet:insufficient-credits"));
        assertThat(api.balance(wallet)).isZero();
        assertThat(ledgerSum(wallet)).isZero();
        assertThat(ledgerCount(wallet, "CHARGE")).isEqualTo(100);
    }

    @Test
    void sameChargeSentTwiceMovesCreditsOnce() {
        String wallet = api.createWalletWith(100);
        String key = newKey();

        var first = api.move(wallet, "charges", key, 30);
        var second = api.move(wallet, "charges", key, 30);

        assertThat(first.status()).isEqualTo(201);
        assertThat(second).isEqualTo(first);
        assertThat(api.balance(wallet)).isEqualTo(70);
        assertThat(ledgerCount(wallet, "CHARGE")).isEqualTo(1);
    }

    @Test
    void rejectedChargeLeavesNoTraceAndCanBeRetriedWithTheSameKey() {
        String wallet = api.createWalletWith(10);
        String key = newKey();

        assertThat(api.move(wallet, "charges", key, 11).status()).isEqualTo(409);
        assertThat(api.balance(wallet)).isEqualTo(10);
        assertThat(ledgerCount(wallet, "CHARGE")).isZero();

        api.move(wallet, "topups", newKey(), 1);
        assertThat(api.move(wallet, "charges", key, 11).status()).isEqualTo(201);
        assertThat(api.balance(wallet)).isZero();
    }

    @Test
    void chargeCannotUseReservedCredits() {
        String wallet = api.createWalletWith(100);
        db.sql("UPDATE wallet SET reserved = 60 WHERE id = ?").param(UUID.fromString(wallet)).update();

        assertThat(api.move(wallet, "charges", newKey(), 41).status()).isEqualTo(409);
        assertThat(api.move(wallet, "charges", newKey(), 40).status()).isEqualTo(201);
    }

    private long ledgerSum(String wallet) {
        return db.sql("SELECT sum(amount) FROM ledger_entry WHERE wallet_id = ?")
                .param(UUID.fromString(wallet)).query(Long.class).single();
    }

    private long ledgerCount(String wallet, String type) {
        return db.sql("SELECT count(*) FROM ledger_entry WHERE wallet_id = ? AND type = ?")
                .param(UUID.fromString(wallet)).param(type).query(Long.class).single();
    }
}
