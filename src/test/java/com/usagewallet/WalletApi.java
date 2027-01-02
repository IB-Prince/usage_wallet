package com.usagewallet;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/** Calls the real HTTP API, by default as the admin account, which may use every endpoint. */
public record WalletApi(RestTestClient http, String user, String password) {

    public WalletApi(RestTestClient http) {
        this(http, "admin", IntegrationTest.ADMIN_PASSWORD);
    }

    public static WalletApi asService(RestTestClient http) {
        return new WalletApi(http, "service", IntegrationTest.SERVICE_PASSWORD);
    }

    public record Response(int status, MediaType contentType, JsonNode body) {

        public String problem() {
            return body.path("type").asString();
        }
    }

    public String createWallet() {
        return post("/api/v1/wallets", null, Map.of("customerId", "customer-" + UUID.randomUUID()))
                .body().get("id").asString();
    }

    public String createWalletWith(long credits) {
        String wallet = createWallet();
        move(wallet, "topups", newKey(), credits);
        return wallet;
    }

    public Response move(String wallet, String operation, String key, long amount) {
        return post("/api/v1/wallets/" + wallet + "/" + operation, key, Map.of("amount", amount));
    }

    public long balance(String wallet) {
        return get("/api/v1/wallets/" + wallet).body().get("balance").asLong();
    }

    public Response get(String path) {
        return send(http.get().uri(path));
    }

    /** A String body is sent as raw JSON. */
    public Response post(String path, String key, Object body) {
        var request = http.method(HttpMethod.POST).uri(path).contentType(MediaType.APPLICATION_JSON).body(body);
        return send(key == null ? request : request.header("Idempotency-Key", key));
    }

    public static String newKey() {
        return UUID.randomUUID().toString();
    }

    private Response send(RestTestClient.RequestHeadersSpec<?> request) {
        var result = request.headers(h -> h.setBasicAuth(user, password))
                .exchange().returnResult(JsonNode.class);
        return new Response(result.getStatus().value(), result.getResponseHeaders().getContentType(),
                result.getResponseBody());
    }
}
