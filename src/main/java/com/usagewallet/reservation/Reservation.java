package com.usagewallet.reservation;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import org.hibernate.annotations.Immutable;

/** Read-only in Java. The status changes only through the conditional updates in {@link ReservationRepository}. */
@Entity
@Immutable
class Reservation {

    enum Status {
        HELD, CAPTURED, RELEASED, EXPIRED
    }

    @Id
    private UUID id;
    private UUID walletId;
    private long amount;
    private Long capturedAmount;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant expiresAt;
    private Instant createdAt;

    protected Reservation() {
    }

    UUID getId() {
        return id;
    }

    UUID getWalletId() {
        return walletId;
    }

    long getAmount() {
        return amount;
    }

    Long getCapturedAmount() {
        return capturedAmount;
    }

    Status getStatus() {
        return status;
    }

    Instant getExpiresAt() {
        return expiresAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
