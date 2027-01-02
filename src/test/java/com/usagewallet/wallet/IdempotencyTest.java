package com.usagewallet.wallet;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class IdempotencyTest {

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
    }

    @Test
    void keyIsRequired() {
        String wallet = api.createWallet();

        for (String badKey : new String[] { null, " ", "k".repeat(256) }) {
            WalletTest.assertInvalid(api.move(wallet, "topups", badKey, 5));
        }
        assertThat(api.balance(wallet)).isZero();
    }

    @Test
    void repeatedRequestMovesCreditsOnceAndReturnsTheSameResponse() {
        String wallet = api.createWallet();
        String key = newKey();

        var first = api.move(wallet, "topups", key, 30);
        var second = api.move(wallet, "topups", key, 30);

        assertThat(first.status()).isEqualTo(201);
        assertThat(second).isEqualTo(first);
        assertThat(api.balance(wallet)).isEqualTo(30);
    }

    @Test
    void simultaneousDuplicatesMoveCreditsOnce() throws Exception {
        String wallet = api.createWallet();
        String key = newKey();

        var responses = Simultaneously.run(50, () -> api.move(wallet, "topups", key, 30));

        assertThat(responses).containsOnly(responses.getFirst());
        assertThat(responses.getFirst().status()).isEqualTo(201);
        assertThat(api.balance(wallet)).isEqualTo(30);
    }

    @Test
    void keyReusedForADifferentRequestIsRejected() {
        String wallet = api.createWallet();
        String key = newKey();
        api.move(wallet, "topups", key, 30);

        var reused = api.move(wallet, "topups", key, 31);

        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.problem()).isEqualTo("urn:usage-wallet:idempotency-key-reused");
        assertThat(api.balance(wallet)).isEqualTo(30);
    }

    /** Requests reject unknown fields, but a response saved by an older version must still be readable. */
    @Test
    void savedResponseWithARemovedFieldIsStillReturned(@Autowired JdbcClient db) {
        String wallet = api.createWallet();
        String key = newKey();
        var first = api.move(wallet, "topups", key, 30);
        db.sql("UPDATE idempotency_record SET response_body = replace(response_body, '{', '{\"removed\":1,') WHERE idempotency_key = ?")
                .param(key).update();

        assertThat(api.move(wallet, "topups", key, 30)).isEqualTo(first);
    }

    @Test
    void sameKeyOnAnotherWalletIsIndependent() {
        String key = newKey();
        for (String wallet : new String[] { api.createWallet(), api.createWallet() }) {
            assertThat(api.move(wallet, "topups", key, 30).status()).isEqualTo(201);
            assertThat(api.balance(wallet)).isEqualTo(30);
        }
    }
}
