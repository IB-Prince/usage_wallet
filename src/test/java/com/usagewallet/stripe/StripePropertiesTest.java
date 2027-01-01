package com.usagewallet.stripe;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class StripePropertiesTest {

    final ApplicationContextRunner app = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("usage-wallet.stripe.app-url=http://localhost", "usage-wallet.stripe.api-base=http://localhost");

    @ParameterizedTest
    @ValueSource(strings = { "sk_live_abc123", "rk_live_abc123", "rkcs_live_abc123", "pk_test_abc123", "abc123" })
    void refusesToStartWithoutATestKeyAndDoesNotLogIt(String key) {
        app.withPropertyValues("usage-wallet.stripe.secret-key=" + key, "usage-wallet.stripe.webhook-secret=whsec_x")
                .run(context -> {
                    assertThat(context).hasFailed();
                    var trace = new StringWriter();
                    context.getStartupFailure().printStackTrace(new PrintWriter(trace));
                    assertThat(trace.toString()).contains("STRIPE_SECRET_KEY must be a test-mode key")
                            .doesNotContain(key);
                });
    }

    /** Otherwise customers could pay without ever getting their credits. */
    @Test
    void refusesToStartWithOnlyOneOfTheTwoSecrets() {
        app.withPropertyValues("usage-wallet.stripe.secret-key=sk_test_x", "usage-wallet.stripe.webhook-secret=")
                .run(context -> assertThat(context).getFailure().hasStackTraceContaining("must be set together"));
        app.withPropertyValues("usage-wallet.stripe.secret-key=", "usage-wallet.stripe.webhook-secret=whsec_x")
                .run(context -> assertThat(context).getFailure().hasStackTraceContaining("must be set together"));
    }

    /** Secret key, restricted key, and the key of an anonymous sandbox from "stripe sandbox create". */
    @ParameterizedTest
    @ValueSource(strings = { "sk_test_x", "rk_test_x", "rkcs_test_x" })
    void startsWithAnyKindOfTestKey(String key) {
        app.withPropertyValues("usage-wallet.stripe.secret-key=" + key, "usage-wallet.stripe.webhook-secret=whsec_x")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void startsWithoutStripe() {
        app.withPropertyValues("usage-wallet.stripe.secret-key=", "usage-wallet.stripe.webhook-secret=")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(StripeProperties.class)
    static class Config {
    }
}
