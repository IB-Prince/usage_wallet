package com.usagewallet;

import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real HTTP server and real PostgreSQL. All users share one cached context and container. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "usage-wallet.security.service-password=" + IntegrationTest.SERVICE_PASSWORD,
        "usage-wallet.security.admin-password=" + IntegrationTest.ADMIN_PASSWORD,
        "DB_APP_PASSWORD=app-test-password",
        "usage-wallet.stripe.secret-key=sk_test_fake",
        "usage-wallet.stripe.webhook-secret=" + IntegrationTest.WEBHOOK_SECRET })
@AutoConfigureRestTestClient
@Import(IntegrationTest.Backends.class)
public @interface IntegrationTest {

    String SERVICE_PASSWORD = "service-test-password";
    String ADMIN_PASSWORD = "admin-test-password";
    String WEBHOOK_SECRET = "whsec_test_secret";

    @TestConfiguration(proxyBeanMethods = false)
    class Backends {

        @Bean
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:18-alpine");
        }

        /** Like production: the owner migrates, and the app runs as its own account. */
        @Bean
        DynamicPropertyRegistrar database(PostgreSQLContainer postgres) {
            return registry -> {
                registry.add("spring.datasource.url", postgres::getJdbcUrl);
                registry.add("spring.flyway.user", postgres::getUsername);
                registry.add("spring.flyway.password", postgres::getPassword);
            };
        }

        @Bean
        FakeStripe fakeStripe() throws IOException {
            return new FakeStripe();
        }

        @Bean
        DynamicPropertyRegistrar fakeStripeUrl(FakeStripe stripe) {
            return registry -> registry.add("usage-wallet.stripe.api-base", stripe::url);
        }
    }
}
