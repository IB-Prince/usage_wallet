package com.usagewallet.security;

import static com.usagewallet.IntegrationTest.ADMIN_PASSWORD;
import static com.usagewallet.IntegrationTest.SERVICE_PASSWORD;
import static com.usagewallet.WalletApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.usagewallet.IntegrationTest;
import com.usagewallet.WalletApi;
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
    @ValueSource(strings = { "/actuator/health", "/v3/api-docs", "/swagger-ui/index.html" })
    void healthAndDocsArePublic(String path) {
        http.get().uri(path).exchange().expectStatus().isOk();
    }

    /** It asks for an account password, so a deployment gets it only on request. */
    @ParameterizedTest
    @ValueSource(strings = { "/", "/index.html", "/app.js" })
    void demoPageIsOffByDefault(String path) {
        http.get().uri(path).exchange().expectStatus().isNotFound();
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

    /** The account a product really uses. Every other test logs in as admin. */
    @Test
    void serviceAccountCanDoEverythingElse() {
        var service = WalletApi.asService(http);
        String wallet = service.createWallet();
        new WalletApi(http).move(wallet, "topups", newKey(), 100);

        assertThat(service.move(wallet, "charges", newKey(), 10).status()).isEqualTo(201);
        String captured = service.move(wallet, "reservations", newKey(), 20).body().get("id").asString();
        assertThat(service.move(wallet, "reservations/" + captured + "/capture", newKey(), 15).status()).isEqualTo(200);
        String released = service.move(wallet, "reservations", newKey(), 20).body().get("id").asString();
        assertThat(service.post("/api/v1/wallets/" + wallet + "/reservations/" + released + "/release", newKey(), "")
                .status()).isEqualTo(200);
        assertThat(service.post("/api/v1/wallets/" + wallet + "/checkouts", newKey(), Map.of("amountCents", 500))
                .status()).isEqualTo(201);
        assertThat(service.get("/api/v1/wallets/" + wallet + "/transactions").status()).isEqualTo(200);
        assertThat(service.balance(wallet)).isEqualTo(75);
    }

    @Test
    void unknownPathReturnsProblemDetails() {
        http.get().uri("/api/v1/nope").headers(h -> h.setBasicAuth("admin", ADMIN_PASSWORD)).exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }
}
