package com.usagewallet.wallet;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Deliberately has no update or delete. */
interface LedgerRepository extends Repository<LedgerEntry, Long> {

    LedgerEntry save(LedgerEntry entry);

    Optional<LedgerEntry> findByWalletIdAndId(UUID walletId, long id);

    @Query("SELECT coalesce(sum(e.amount), 0) FROM LedgerEntry e WHERE e.correctsEntryId = :entryId")
    long sumOfCorrections(long entryId);

    boolean existsByStripeSessionId(String stripeSessionId);

    List<LedgerEntry> findByWalletIdAndIdLessThanOrderByIdDesc(UUID walletId, long before, Limit limit);
}
