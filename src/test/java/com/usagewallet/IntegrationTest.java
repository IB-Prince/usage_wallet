package com.usagewallet;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real HTTP server and real PostgreSQL. All users share one cached context and container. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "usage-wallet.security.service-password=" + IntegrationTest.SERVICE_PASSWORD,
        "usage-wallet.security.admin-password=" + IntegrationTest.ADMIN_PASSWORD })
@AutoConfigureRestTestClient
@Import(IntegrationTest.Postgres.class)
public @interface IntegrationTest {

    String SERVICE_PASSWORD = "service-test-password";
    String ADMIN_PASSWORD = "admin-test-password";

    @TestConfiguration(proxyBeanMethods = false)
    class Postgres {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:18-alpine");
        }
    }
}
