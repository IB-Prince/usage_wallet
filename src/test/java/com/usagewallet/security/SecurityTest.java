package com.usagewallet.security;

import static com.usagewallet.IntegrationTest.ADMIN_PASSWORD;
import static com.usagewallet.IntegrationTest.SERVICE_PASSWORD;

import com.usagewallet.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

@IntegrationTest
class SecurityTest {

    static final String WALLET = "/api/v1/wallets/00000000-0000-0000-0000-000000000000";

    @Autowired
    RestTestClient http;

    @ParameterizedTest
    @ValueSource(strings = { "/", "/app.js", "/actuator/health", "/v3/api-docs", "/swagger-ui/index.html" })
    void pageHealthAndDocsArePublic(String path) {
        http.get().uri(path).exchange().expectStatus().isOk();
    }

    @Test
    void apiRejectsMissingCredentials() {
        http.get().uri(WALLET).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().exists(HttpHeaders.WWW_AUTHENTICATE)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }

    @Test
    void apiRejectsWrongPassword() {
        http.get().uri(WALLET).headers(h -> h.setBasicAuth("service", "wrong")).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/topups", "/adjustments" })
    void serviceAccountCannotCreateCredits(String operation) {
        http.post().uri(WALLET + operation).headers(h -> h.setBasicAuth("service", SERVICE_PASSWORD)).exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(403);
    }

    @Test
    void unknownPathReturnsProblemDetails() {
        http.get().uri("/api/v1/nope").headers(h -> h.setBasicAuth("admin", ADMIN_PASSWORD)).exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }
}
