package com.usagewallet.wallet;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
class LedgerEntry {

    enum Type {
        TOPUP, CHARGE, CAPTURE, ADJUSTMENT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID walletId;
    @Enumerated(EnumType.STRING)
    private Type type;
    private long amount;
    private long balanceAfter;
    private UUID reservationId;
    private String stripeSessionId;
    private Long correctsEntryId;
    private String reason;
    @Generated
    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    LedgerEntry(UUID walletId, Type type, long amount, long balanceAfter, UUID reservationId,
            String stripeSessionId, Long correctsEntryId, String reason) {
        this.walletId = walletId;
        this.type = type;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.reservationId = reservationId;
        this.stripeSessionId = stripeSessionId;
        this.correctsEntryId = correctsEntryId;
        this.reason = reason;
    }

    Long getId() {
        return id;
    }

    Type getType() {
        return type;
    }

    long getAmount() {
        return amount;
    }

    long getBalanceAfter() {
        return balanceAfter;
    }

    UUID getReservationId() {
        return reservationId;
    }

    Long getCorrectsEntryId() {
        return correctsEntryId;
    }

    String getReason() {
        return reason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
