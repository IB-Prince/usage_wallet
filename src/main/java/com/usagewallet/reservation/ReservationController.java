package com.usagewallet.reservation;

import static com.usagewallet.wallet.WalletService.MAX_AMOUNT;

import java.util.UUID;

import com.usagewallet.idempotency.Idempotency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/wallets/{walletId}/reservations")
class ReservationController {

    static final int DEFAULT_EXPIRY_SECONDS = 15 * 60;
    static final int MAX_EXPIRY_SECONDS = 24 * 60 * 60;

    /** The expiry is optional and defaults to 15 minutes. */
    record ReserveRequest(
            @NotNull @Positive @Max(MAX_AMOUNT) Long amount,
            @Min(1) @Max(MAX_EXPIRY_SECONDS) Integer expiresInSeconds) {
    }

    record CaptureRequest(@NotNull @Positive @Max(MAX_AMOUNT) Long amount) {
    }

    private final ReservationService reservations;
    private final Idempotency idempotency;

    ReservationController(ReservationService reservations, Idempotency idempotency) {
        this.reservations = reservations;
        this.idempotency = idempotency;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ReservationResponse reserve(@PathVariable UUID walletId, @RequestHeader(Idempotency.HEADER) String key,
            @Valid @RequestBody ReserveRequest request) {
        int expiry = request.expiresInSeconds() == null ? DEFAULT_EXPIRY_SECONDS : request.expiresInSeconds();
        return idempotency.once(walletId, key, "reserve", request, ReservationResponse.class,
                () -> reservations.reserve(walletId, request.amount(), expiry));
    }

    /** Charges the real cost and frees the rest. A reservation can be captured once. */
    @PostMapping("/{reservationId}/capture")
    ReservationResponse capture(@PathVariable UUID walletId, @PathVariable UUID reservationId,
            @RequestHeader(Idempotency.HEADER) String key, @Valid @RequestBody CaptureRequest request) {
        return idempotency.once(walletId, key, "capture:" + reservationId, request, ReservationResponse.class,
                () -> reservations.capture(walletId, reservationId, request.amount()));
    }

    @PostMapping("/{reservationId}/release")
    ReservationResponse release(@PathVariable UUID walletId, @PathVariable UUID reservationId,
            @RequestHeader(Idempotency.HEADER) String key) {
        return idempotency.once(walletId, key, "release:" + reservationId, null, ReservationResponse.class,
                () -> reservations.release(walletId, reservationId));
    }
}
