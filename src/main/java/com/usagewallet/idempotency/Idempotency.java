package com.usagewallet.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.usagewallet.error.Problems;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
public class Idempotency {

    public static final String HEADER = "Idempotency-Key";

    private record Stored(String requestHash, String responseBody) {
    }

    private final JdbcClient db;
    private final JsonMapper json;

    Idempotency(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    /**
     * Runs the action once per wallet and key, and returns the saved response for repeats.
     * The key, the action and the response commit together. If the action throws, the key stays unused.
     */
    // ponytail: records are kept forever, add a cleanup job when the table size matters
    @Transactional
    public <T> T once(UUID walletId, String key, String operation, Object request, Class<T> responseType,
            Supplier<T> action) {
        requireValid(key);
        String hash = hash(operation, request);

        // If another transaction holds the same key, this insert waits until that one commits or rolls back.
        int claimed = db.sql("""
                INSERT INTO idempotency_record (wallet_id, idempotency_key, request_hash)
                SELECT id, :key, :hash FROM wallet WHERE id = :wallet
                ON CONFLICT DO NOTHING""")
                .param("wallet", walletId).param("key", key).param("hash", hash).update();

        if (claimed == 0) {
            return saved(walletId, key, operation, request, responseType).orElseThrow(Problems::walletNotFound);
        }

        T response = action.get();
        db.sql("""
                UPDATE idempotency_record SET response_body = :body
                WHERE wallet_id = :wallet AND idempotency_key = :key""")
                .param("body", json.writeValueAsString(response)).param("wallet", walletId).param("key", key).update();
        return response;
    }

    /** The response to an earlier request with this key, if there was one. */
    public <T> Optional<T> saved(UUID walletId, String key, String operation, Object request, Class<T> responseType) {
        requireValid(key);
        return db.sql("""
                SELECT request_hash, response_body FROM idempotency_record
                WHERE wallet_id = :wallet AND idempotency_key = :key""")
                .param("wallet", walletId).param("key", key).query(Stored.class).optional().map(stored -> {
                    if (!stored.requestHash().equals(hash(operation, request))) {
                        throw Problems.idempotencyKeyReused();
                    }
                    // A saved response may have a field that a later version removed.
                    return json.readerFor(responseType).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                            .readValue(stored.responseBody());
                });
    }

    private String hash(String operation, Object request) {
        return sha256(operation + ":" + json.writeValueAsString(request));
    }

    /** A key for an outside service, unique per wallet and short enough for any length of input. */
    public static String scopedKey(UUID walletId, String key) {
        requireValid(key);
        return sha256(walletId + ":" + key);
    }

    private static void requireValid(String key) {
        if (key.isBlank() || key.length() > 255) {
            throw Problems.invalidRequest("Idempotency-Key must have 1 to 255 characters.");
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
