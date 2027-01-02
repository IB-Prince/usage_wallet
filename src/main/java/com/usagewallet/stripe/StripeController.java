package com.usagewallet.stripe;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.usagewallet.error.Problems;
import com.usagewallet.idempotency.Idempotency;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class StripeController {

    /** Far above the size of a checkout event. */
    static final int MAX_EVENT_BYTES = 1024 * 1024;

    /** The limits are Stripe's own for one USD payment. */
    record CheckoutRequest(@NotNull @Min(50) @Max(99_999_999) Long amountCents) {
    }

    private final StripeCheckout checkout;
    private final StripeWebhook webhook;

    StripeController(StripeCheckout checkout, StripeWebhook webhook) {
        this.checkout = checkout;
        this.webhook = webhook;
    }

    /** Returns a Stripe payment page to send the customer to. 1 cent buys 10 credits. */
    @PostMapping("/wallets/{walletId}/checkouts")
    @ResponseStatus(HttpStatus.CREATED)
    CheckoutResponse start(@PathVariable UUID walletId, @RequestHeader(Idempotency.HEADER) String key,
            @Valid @RequestBody CheckoutRequest request) {
        return checkout.start(walletId, key, request.amountCents());
    }

    /** Called by Stripe. The signature covers the exact bytes, so the body is read raw, but only up to a limit. */
    @PostMapping("/stripe/webhook")
    @SecurityRequirements
    void webhook(InputStream body, @RequestHeader("Stripe-Signature") String signature) throws IOException {
        byte[] payload = body.readNBytes(MAX_EVENT_BYTES + 1);
        if (payload.length > MAX_EVENT_BYTES) {
            throw Problems.eventTooLarge();
        }
        webhook.receive(new String(payload, StandardCharsets.UTF_8), signature);
    }
}
