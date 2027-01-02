package com.usagewallet.stripe;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.stripe.net.Webhook;
import com.usagewallet.IntegrationTest;
import com.usagewallet.Simultaneously;
import com.usagewallet.WalletApi;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class WebhookTest {

    static final String COMPLETED = "checkout.session.completed";
    static final String ASYNC_PAID = "checkout.session.async_payment_succeeded";

    @Autowired
    RestTestClient http;

    @Autowired
    JdbcClient db;

    WalletApi api;
    String wallet;
    String session;

    @BeforeEach
    void setUp() {
        api = new WalletApi(http);
        wallet = api.createWallet();
        session = id("cs_test_");
    }

    @Test
    void paidCheckoutTopsUpTheWallet() {
        assertThat(send(event(id("evt_"), COMPLETED, "paid", wallet))).isEqualTo(200);

        assertThat(api.balance(wallet)).isEqualTo(5000);
        assertThat(api.get("/api/v1/wallets/" + wallet + "/transactions").body()
                .get("items").get(0).get("type").asString()).isEqualTo("TOPUP");
    }

    @Test
    void repeatedEventIsProcessedOnce() throws Exception {
        String event = event(id("evt_"), COMPLETED, "paid", wallet);

        assertThat(Simultaneously.run(20, () -> send(event))).containsOnly(200);
        assertThat(send(event)).isEqualTo(200);

        assertThat(api.balance(wallet)).isEqualTo(5000);
    }

    /** Stripe can send two different events about one payment. */
    @Test
    void differentEventsForOnePaymentCreditItOnce() throws Exception {
        var turn = new AtomicInteger();

        var statuses = Simultaneously.run(20, () -> send(event(id("evt_"),
                turn.getAndIncrement() % 2 == 0 ? COMPLETED : ASYNC_PAID, "paid", wallet)));

        assertThat(statuses).containsOnly(200);
        assertThat(api.balance(wallet)).isEqualTo(5000);
    }

    @Test
    void delayedPaymentIsCreditedOnlyWhenItSucceeds() {
        assertThat(send(event(id("evt_"), COMPLETED, "unpaid", wallet))).isEqualTo(200);
        assertThat(api.balance(wallet)).isZero();

        assertThat(send(event(id("evt_"), ASYNC_PAID, "paid", wallet))).isEqualTo(200);
        assertThat(api.balance(wallet)).isEqualTo(5000);
    }

    @Test
    void eventsThatAreNotOursAreAcknowledgedAndIgnored() {
        assertThat(send(event(id("evt_"), "checkout.session.expired", "paid", wallet))).isEqualTo(200);
        assertThat(send(event(id("evt_"), COMPLETED, "paid", wallet).replace("usage_wallet_", "other_app_")))
                .isEqualTo(200);
        assertThat(api.balance(wallet)).isZero();
    }

    @Test
    void forgedOrOldEventsAreRejected() throws Exception {
        String event = event(id("evt_"), COMPLETED, "paid", wallet);
        long now = Instant.now().getEpochSecond();

        assertThat(send(event, null)).isEqualTo(400);
        assertThat(send(event, "nonsense")).isEqualTo(400);
        assertThat(send(event, Webhook.Signature.generateSignatureHeader(event, "whsec_wrong", now))).isEqualTo(400);
        assertThat(send(event.replace("5000", "9000"), sign(event, now))).isEqualTo(400);
        assertThat(send(event, sign(event, now - 600))).isEqualTo(400);

        assertThat(api.balance(wallet)).isZero();
    }

    @Test
    void liveModeEventIsRejected() {
        String event = event(id("evt_"), COMPLETED, "paid", wallet)
                .replace("\"livemode\": false", "\"livemode\": true");

        assertThat(send(event)).isEqualTo(400);
        assertThat(api.balance(wallet)).isZero();
    }

    /** An error makes Stripe retry and show the failure in its dashboard, so a payment is not silently lost. */
    @Test
    void paymentForAnUnknownWalletFailsAndIsCreditedByALaterRetry() {
        UUID unknown = UUID.randomUUID();
        String event = event(id("evt_"), COMPLETED, "paid", unknown.toString());

        assertThat(send(event)).isEqualTo(404);

        db.sql("INSERT INTO wallet (id, customer_id) VALUES (?, ?)").params(unknown, "customer-" + unknown).update();
        assertThat(send(event)).isEqualTo(200);
        assertThat(api.balance(unknown.toString())).isEqualTo(5000);
    }

    /** Anyone can call this endpoint, so it must not read an endless body into memory. */
    @Test
    void oversizedBodyIsRejected() {
        assertThat(send("x".repeat(StripeController.MAX_EVENT_BYTES + 1), "t=1,v1=junk")).isEqualTo(413);
        assertThat(send("x".repeat(StripeController.MAX_EVENT_BYTES), "t=1,v1=junk")).isEqualTo(400);
    }

    /** Otherwise junk requests compete with real charges for the few connections. */
    @Test
    void forgedEventIsRejectedWithoutADatabaseConnection(@Autowired HikariDataSource pool) throws Exception {
        List<Connection> all = new ArrayList<>();
        try {
            for (int i = 0; i < pool.getMaximumPoolSize(); i++) {
                all.add(pool.getConnection());
            }
            assertThat(CompletableFuture.supplyAsync(() -> send("{}", "t=1,v1=junk")).get(5, TimeUnit.SECONDS))
                    .isEqualTo(400);
        } finally {
            for (Connection connection : all) {
                connection.close();
            }
        }
    }

    private String event(String eventId, String type, String paymentStatus, String walletId) {
        return """
                {"id": "%s", "object": "event", "livemode": false, "type": "%s", "data": {"object": {
                  "id": "%s", "object": "checkout.session", "payment_status": "%s",
                  "metadata": {"usage_wallet_id": "%s", "usage_wallet_credits": "5000"}}}}"""
                .formatted(eventId, type, session, paymentStatus, walletId);
    }

    private int send(String event) {
        return send(event, sign(event, Instant.now().getEpochSecond()));
    }

    /** Stripe does not log in. The signature is the only proof. */
    private int send(String event, String signature) {
        var request = http.post().uri("/api/v1/stripe/webhook").contentType(MediaType.APPLICATION_JSON).body(event);
        if (signature != null) {
            request.header("Stripe-Signature", signature);
        }
        return request.exchange().returnResult().getStatus().value();
    }

    private static String sign(String event, long timestamp) {
        try {
            return Webhook.Signature.generateSignatureHeader(event, IntegrationTest.WEBHOOK_SECRET, timestamp);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String id(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "");
    }
}
