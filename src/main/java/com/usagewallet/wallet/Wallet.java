package com.usagewallet.wallet;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.Immutable;

/** Read-only in Java. Balances change only through the conditional updates in {@link WalletRepository}. */
@Entity
@Immutable
class Wallet {

    @Id
    private UUID id;
    private String customerId;
    private long balance;
    private long reserved;
    private Instant createdAt;

    protected Wallet() {
    }

    UUID getId() {
        return id;
    }

    String getCustomerId() {
        return customerId;
    }

    long getBalance() {
        return balance;
    }

    long getReserved() {
        return reserved;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
