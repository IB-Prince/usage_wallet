package com.usagewallet.stripe;

import java.util.UUID;

import com.stripe.StripeClient;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.StripeException;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.LineItem;
import com.usagewallet.error.Problems;
import com.usagewallet.idempotency.Idempotency;
import com.usagewallet.wallet.WalletService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Starts a payment. Credits are added only when Stripe confirms it through {@link StripeWebhook}. */
@Service
class StripeCheckout {

    /** 1 credit is worth $0.001. */
    static final long CREDITS_PER_CENT = 10;
    static final String WALLET_ID = "usage_wallet_id";
    /** Fixed when the payment starts, so a later price change cannot affect it. */
    static final String CREDITS = "usage_wallet_credits";

    private static final Logger log = LoggerFactory.getLogger(StripeCheckout.class);

    private final StripeProperties properties;
    private final WalletService wallets;
    private final Idempotency idempotency;
    private final StripeClient stripe;

    StripeCheckout(StripeProperties properties, WalletService wallets, Idempotency idempotency) {
        this.properties = properties;
        this.wallets = wallets;
        this.idempotency = idempotency;
        this.stripe = !properties.enabled() ? null : StripeClient.builder()
                .setApiKey(properties.secretKey())
                .setApiBase(properties.apiBase())
                .setConnectTimeout(5_000)
                .setReadTimeout(20_000)
                .setMaxNetworkRetries(2)
                .build();
    }

    /**
     * No database transaction is open during the network call. Until the response is saved, Stripe enforces
     * the idempotency key. Afterwards we do, because Stripe forgets keys and would start a second payment.
     */
    CheckoutResponse start(UUID walletId, String key, long amountCents) {
        String stripeKey = Idempotency.scopedKey(walletId, key);
        if (stripe == null) {
            throw Problems.stripeDisabled();
        }
        wallets.requireWallet(walletId);
        var saved = idempotency.saved(walletId, key, "checkout", amountCents, CheckoutResponse.class);
        if (saved.isPresent()) {
            return saved.get();
        }
        long credits = amountCents * CREDITS_PER_CENT;
        var params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(properties.appUrl() + "/?wallet=" + walletId + "&checkout=success")
                .setCancelUrl(properties.appUrl() + "/?wallet=" + walletId + "&checkout=cancelled")
                .putMetadata(WALLET_ID, walletId.toString())
                .putMetadata(CREDITS, Long.toString(credits))
                .addLineItem(LineItem.builder()
                        .setQuantity(1L)
                        .setPriceData(LineItem.PriceData.builder()
                                .setCurrency("usd")
                                .setUnitAmount(amountCents)
                                .setProductData(LineItem.PriceData.ProductData.builder()
                                        .setName(credits + " credits")
                                        .build())
                                .build())
                        .build())
                .build();
        try {
            var session = stripe.v1().checkout().sessions()
                    .create(params, RequestOptions.builder().setIdempotencyKey(stripeKey).build());
            var response = new CheckoutResponse(session.getId(), session.getUrl(), amountCents, credits);
            return idempotency.once(walletId, key, "checkout", amountCents, CheckoutResponse.class, () -> response);
        } catch (IdempotencyException e) {
            throw Problems.idempotencyKeyReused();
        } catch (StripeException e) {
            log.error("Stripe checkout failed: type={} status={} request={}", e.getClass().getSimpleName(),
                    e.getStatusCode(), e.getRequestId());
            throw Problems.stripeError();
        }
    }
}
