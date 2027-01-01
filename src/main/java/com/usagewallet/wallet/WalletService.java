package com.usagewallet.wallet;

import java.util.UUID;

import com.usagewallet.error.Problems;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WalletService {

    private final WalletRepository wallets;
    private final LedgerRepository ledger;

    WalletService(WalletRepository wallets, LedgerRepository ledger) {
        this.wallets = wallets;
        this.ledger = ledger;
    }

    @Transactional
    WalletResponse create(String customerId) {
        UUID id = UUID.randomUUID();
        if (wallets.insertIfAbsent(id, customerId) == 0) {
            throw Problems.walletExists(wallets.findByCustomerId(customerId).orElseThrow().getId());
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    WalletResponse get(UUID id) {
        return wallets.findById(id).map(WalletResponse::of).orElseThrow(Problems::walletNotFound);
    }

    @Transactional
    TransactionResponse topUp(UUID walletId, long amount) {
        return move(walletId, LedgerEntry.Type.TOPUP, amount, null, null);
    }

    @Transactional
    TransactionResponse charge(UUID walletId, long amount) {
        return move(walletId, LedgerEntry.Type.CHARGE, -amount, null, null);
    }

    @Transactional
    TransactionResponse adjust(UUID walletId, long amount, String reason, Long correctsEntryId) {
        if (amount == 0) {
            throw Problems.invalidRequest("amount must not be zero.");
        }
        if (correctsEntryId != null && !ledger.existsByWalletIdAndId(walletId, correctsEntryId)) {
            throw Problems.invalidRequest("correctsEntryId is not an entry of this wallet.");
        }
        return move(walletId, LedgerEntry.Type.ADJUSTMENT, amount, correctsEntryId, reason);
    }

    @Transactional(readOnly = true)
    HistoryResponse history(UUID walletId, long before, int limit) {
        get(walletId);
        // One extra row tells us whether there is another page.
        var entries = ledger.findByWalletIdAndIdLessThanOrderByIdDesc(walletId, before, Limit.of(limit + 1));
        var items = entries.stream().limit(limit).map(TransactionResponse::of).toList();
        return new HistoryResponse(items, entries.size() > limit ? items.getLast().id() : null);
    }

    /** The only place that changes a balance: the update and its ledger entry always commit together. */
    private TransactionResponse move(UUID walletId, LedgerEntry.Type type, long amount, Long correctsEntryId,
            String reason) {
        if (wallets.addToBalance(walletId, amount) == 0) {
            throw Problems.insufficientCredits();
        }
        long balanceAfter = wallets.findById(walletId).orElseThrow().getBalance();
        return TransactionResponse.of(ledger.save(
                new LedgerEntry(walletId, type, amount, balanceAfter, correctsEntryId, reason)));
    }
}
