package com.usagewallet.reservation;

import java.time.Instant;
import java.util.UUID;

record ReservationResponse(UUID id, UUID walletId, long amount, Long capturedAmount, Reservation.Status status,
        Instant expiresAt, Instant createdAt) {

    static ReservationResponse of(Reservation r) {
        return new ReservationResponse(r.getId(), r.getWalletId(), r.getAmount(), r.getCapturedAmount(),
                r.getStatus(), r.getExpiresAt(), r.getCreatedAt());
    }
}
