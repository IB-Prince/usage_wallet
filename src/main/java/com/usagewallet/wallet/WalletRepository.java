package com.usagewallet.wallet;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface WalletRepository extends Repository<Wallet, UUID> {

    Optional<Wallet> findById(UUID id);

    Optional<Wallet> findByCustomerId(String customerId);

    /** Returns 0 if the customer already has a wallet. */
    @Modifying
    @Query(nativeQuery = true,
            value = "INSERT INTO wallet (id, customer_id) VALUES (:id, :customerId) ON CONFLICT (customer_id) DO NOTHING")
    int insertIfAbsent(UUID id, String customerId);

    /**
     * Adds a positive or negative amount, unless that would take credits the wallet does not have available.
     * Returns 0 in that case. PostgreSQL rechecks the condition after waiting for a concurrent update,
     * and the row stays locked until commit.
     */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE wallet SET balance = balance + :amount
            WHERE id = :id AND balance - reserved + :amount >= 0""")
    int addToBalance(UUID id, long amount);
}
