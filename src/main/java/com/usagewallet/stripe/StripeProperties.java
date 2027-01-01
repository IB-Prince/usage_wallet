package com.usagewallet.stripe;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Checked here and not with annotations, because a validation error would print the rejected key in the logs. */
@ConfigurationProperties("usage-wallet.stripe")
record StripeProperties(String secretKey, String webhookSecret, String appUrl, String apiBase) {

    StripeProperties {
        if (secretKey.isBlank() != webhookSecret.isBlank()) {
            throw new IllegalArgumentException("STRIPE_SECRET_KEY and STRIPE_WEBHOOK_SECRET must be set together");
        }
        if (!secretKey.isBlank() && !secretKey.startsWith("sk_test_") && !secretKey.startsWith("rk_test_")) {
            throw new IllegalArgumentException("STRIPE_SECRET_KEY must be a test-mode key");
        }
    }

    boolean enabled() {
        return !secretKey.isBlank();
    }

    @Override
    public String toString() {
        return "StripeProperties[hidden]";
    }
}
