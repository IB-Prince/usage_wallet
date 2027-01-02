package com.usagewallet.stripe;

import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.usagewallet.FakeStripe;
import com.usagewallet.IntegrationTest;
import com.usagewallet.WalletApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class CheckoutTest {

    @Autowired
    FakeStripe stripe;

    WalletApi api;

    @BeforeEach
    void setUp(@Autowired RestTestClient http) {
        api = new WalletApi(http);
        stripe.reset();
    }

    @Test
    void checkoutReturnsAPaymentLinkAndCreditsNothingYet() {
        String wallet = api.createWallet();

        var checkout = checkout(wallet, newKey(), 500);

        assertThat(checkout.status()).isEqualTo(201);
        assertThat(checkout.body().get("sessionId").asString()).isEqualTo("cs_test_1");
        assertThat(checkout.body().get("url").asString()).startsWith("https://checkout.stripe.com/");
        assertThat(checkout.body().get("amountCents").asLong()).isEqualTo(500);
        assertThat(checkout.body().get("credits").asLong()).isEqualTo(5000);
        assertThat(api.balance(wallet)).isZero();

        assertThat(stripe.requests).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("/v1/checkout/sessions");
            assertThat(request.form()).contains("mode=payment", "[unit_amount]=500", "[currency]=usd",
                    "metadata[usage_wallet_id]=" + wallet, "metadata[usage_wallet_credits]=5000");
        });
    }

    @Test
    void retryAfterAFailureUsesTheSameStripeIdempotencyKey() {
        String wallet = api.createWallet();
        String key = newKey();

        stripe.status = 400;
        assertThat(checkout(wallet, key, 500).status()).isEqualTo(502);
        stripe.status = 200;
        checkout(wallet, key, 500);
        checkout(api.createWallet(), key, 500);

        var keys = stripe.requests.stream().map(FakeStripe.Request::idempotencyKey).toList();
        assertThat(keys.get(0)).isEqualTo(keys.get(1)).isNotEqualTo(keys.get(2));
    }

    /** Stripe forgets a key after a while. Asking it again could open a second payment for the same purchase. */
    @Test
    void repeatedRequestReturnsTheFirstPaymentWithoutAskingStripeAgain() {
        String wallet = api.createWallet();
        String key = newKey();

        var first = checkout(wallet, key, 500);
        stripe.response = stripe.response.replace("cs_test_1", "cs_test_2");

        assertThat(checkout(wallet, key, 500)).isEqualTo(first);
        assertThat(stripe.requests).hasSize(1);

        var changed = checkout(wallet, key, 600);
        assertThat(changed.status()).isEqualTo(422);
        assertThat(changed.problem()).isEqualTo("urn:usage-wallet:idempotency-key-reused");
        assertThat(stripe.requests).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(longs = { 0, 49, 100_000_000 })
    void amountOutsideStripeLimitsIsRejected(long cents) {
        assertThat(checkout(api.createWallet(), newKey(), cents).status()).isEqualTo(400);
        assertThat(stripe.requests).isEmpty();
    }

    @Test
    void keyAndWalletAreRequired() {
        assertThat(checkout(api.createWallet(), null, 500).status()).isEqualTo(400);
        assertThat(checkout(newKey(), newKey(), 500).status()).isEqualTo(404);
        assertThat(stripe.requests).isEmpty();
    }

    @Test
    void stripeErrorsBecomeProblemDetails() {
        stripe.status = 400;
        stripe.response = "{\"error\":{\"type\":\"idempotency_error\",\"message\":\"reused\"}}";
        var reused = checkout(api.createWallet(), newKey(), 500);
        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.problem()).isEqualTo("urn:usage-wallet:idempotency-key-reused");

        stripe.response = "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"secret detail\"}}";
        var failed = checkout(api.createWallet(), newKey(), 500);
        assertThat(failed.status()).isEqualTo(502);
        assertThat(failed.problem()).isEqualTo("urn:usage-wallet:stripe-error");
        assertThat(failed.body().toString()).doesNotContain("secret detail");
    }

    private WalletApi.Response checkout(String wallet, String key, long cents) {
        return api.post("/api/v1/wallets/" + wallet + "/checkouts", key, Map.of("amountCents", cents));
    }
}
