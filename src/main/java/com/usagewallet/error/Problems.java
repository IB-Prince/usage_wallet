package com.usagewallet.error;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Errors clients can act on. The problem type is stable; the detail text is not. */
public final class Problems {

    private Problems() {
    }

    public static ErrorResponseException invalidRequest(String detail) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", detail);
    }

    public static ErrorResponseException walletNotFound() {
        return problem(HttpStatus.NOT_FOUND, "wallet-not-found", "No wallet has this id.");
    }

    public static ErrorResponseException walletExists(UUID walletId) {
        var problem = problem(HttpStatus.CONFLICT, "wallet-exists", "This customer already has a wallet.");
        problem.getBody().setProperty("walletId", walletId);
        return problem;
    }

    public static ErrorResponseException insufficientCredits() {
        return problem(HttpStatus.CONFLICT, "insufficient-credits", "The wallet does not have enough available credits.");
    }

    public static ErrorResponseException reservationNotFound() {
        return problem(HttpStatus.NOT_FOUND, "reservation-not-found", "This wallet has no reservation with this id.");
    }

    public static ErrorResponseException reservationClosed() {
        return problem(HttpStatus.CONFLICT, "reservation-closed",
                "The reservation was already captured or released, or it has expired.");
    }

    public static ErrorResponseException captureExceedsReservation() {
        return problem(HttpStatus.CONFLICT, "capture-exceeds-reservation",
                "A capture cannot be larger than the reserved amount.");
    }

    public static ErrorResponseException stripeDisabled() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "stripe-disabled", "Stripe is not configured on this server.");
    }

    public static ErrorResponseException stripeError() {
        return problem(HttpStatus.BAD_GATEWAY, "stripe-error", "Stripe could not start the payment. Try again.");
    }

    public static ErrorResponseException eventTooLarge() {
        return problem(HttpStatus.CONTENT_TOO_LARGE, "event-too-large", "The event is too large.");
    }

    public static ErrorResponseException idempotencyKeyReused() {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency-key-reused",
                "This Idempotency-Key was already used for a different request.");
    }

    private static ErrorResponseException problem(HttpStatus status, String type, String detail) {
        var body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setType(URI.create("urn:usage-wallet:" + type));
        return new ErrorResponseException(status, body, null);
    }
}
