package com.usagewallet.stripe;

import java.util.Set;
import java.util.UUID;

import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;
import com.usagewallet.error.Problems;
import com.usagewallet.wallet.WalletService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class StripeWebhook {

    /** The second type is for payment methods that confirm later, such as bank debits. */
    private static final Set<String> PAYMENT_EVENTS =
            Set.of("checkout.session.completed", "checkout.session.async_payment_succeeded");
    private static final Logger log = LoggerFactory.getLogger(StripeWebhook.class);

    private final StripeProperties properties;
    private final WalletService wallets;
    private final JdbcClient db;
    private final JsonMapper json;

    StripeWebhook(StripeProperties properties, WalletService wallets, JdbcClient db, JsonMapper json) {
        this.properties = properties;
        this.wallets = wallets;
        this.db = db;
        this.json = json;
    }

    /** The event record and the top-up commit together. If anything fails, Stripe sends the event again. */
    @Transactional
    void receive(String payload, String signature) {
        if (!properties.enabled()) {
            throw Problems.stripeDisabled();
        }
        try {
            Webhook.Signature.verifyHeader(payload, signature, properties.webhookSecret(), Webhook.DEFAULT_TOLERANCE);
        } catch (SignatureVerificationException e) {
            throw Problems.invalidRequest("The Stripe signature is not valid.");
        }

        // Read only the few stable fields we need, so the account's Stripe API version does not matter.
        JsonNode event = json.readTree(payload);
        if (event.path("livemode").asBoolean(true)) {
            throw Problems.invalidRequest("Only test-mode events are accepted.");
        }
        JsonNode session = event.path("data").path("object");
        JsonNode metadata = session.path("metadata");
        if (!PAYMENT_EVENTS.contains(event.path("type").asString())
                || !session.path("payment_status").asString().equals("paid")
                || !metadata.has(StripeCheckout.WALLET_ID)) {
            return;
        }

        String eventId = event.get("id").asString();
        int isNew = db.sql("INSERT INTO stripe_event (event_id, type) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(eventId, event.get("type").asString()).update();
        if (isNew == 0) {
            return;
        }
        UUID walletId = UUID.fromString(metadata.get(StripeCheckout.WALLET_ID).asString());
        long credits = Long.parseLong(metadata.get(StripeCheckout.CREDITS).asString());
        boolean credited = wallets.topUpFromStripe(walletId, credits, session.get("id").asString());
        log.info("Stripe event {} for wallet {}: {}", eventId, walletId,
                credited ? "credited " + credits : "payment was already credited");
    }
}
