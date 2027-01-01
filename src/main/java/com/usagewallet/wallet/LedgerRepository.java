package com.usagewallet.wallet;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.repository.Repository;

/** Deliberately has no update or delete. */
interface LedgerRepository extends Repository<LedgerEntry, Long> {

    LedgerEntry save(LedgerEntry entry);

    boolean existsByWalletIdAndId(UUID walletId, long id);

    boolean existsByStripeSessionId(String stripeSessionId);

    List<LedgerEntry> findByWalletIdAndIdLessThanOrderByIdDesc(UUID walletId, long before, Limit limit);
}
