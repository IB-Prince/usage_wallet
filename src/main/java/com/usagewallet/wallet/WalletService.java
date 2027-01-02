package com.usagewallet.wallet;

import java.util.UUID;

import com.usagewallet.error.Problems;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletService {

    /** Largest amount accepted in one request. */
    public static final long MAX_AMOUNT = 1_000_000_000_000L;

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
        return move(walletId, LedgerEntry.Type.TOPUP, amount, 0, null, null, null, null);
    }

    /** Returns false if this payment was already credited. */
    @Transactional
    public boolean topUpFromStripe(UUID walletId, long credits, String stripeSessionId) {
        lock(walletId); // so two events for one payment are checked in turn
        if (ledger.existsByStripeSessionId(stripeSessionId)) {
            return false;
        }
        move(walletId, LedgerEntry.Type.TOPUP, credits, 0, null, stripeSessionId, null, null);
        return true;
    }

    @Transactional
    TransactionResponse charge(UUID walletId, long amount) {
        return move(walletId, LedgerEntry.Type.CHARGE, -amount, 0, null, null, null, null);
    }

    @Transactional
    TransactionResponse adjust(UUID walletId, long amount, String reason, Long correctsEntryId) {
        if (amount == 0) {
            throw Problems.invalidRequest("amount must not be zero.");
        }
        if (correctsEntryId != null) {
            lock(walletId); // so two corrections of one entry are checked in turn
            requireWithinEntry(walletId, correctsEntryId, amount);
        }
        return move(walletId, LedgerEntry.Type.ADJUSTMENT, amount, 0, null, null, correctsEntryId, reason);
    }

    @Transactional(readOnly = true)
    public void requireWallet(UUID id) {
        get(id);
    }

    @Transactional(readOnly = true)
    HistoryResponse history(UUID walletId, long before, int limit) {
        get(walletId);
        // One extra row tells us whether there is another page.
        var entries = ledger.findByWalletIdAndIdLessThanOrderByIdDesc(walletId, before, Limit.of(limit + 1));
        var items = entries.stream().limit(limit).map(TransactionResponse::of).toList();
        return new HistoryResponse(items, entries.size() > limit ? items.getLast().id() : null);
    }

    /** Sets credits aside. This is not a ledger entry, because nothing has been spent. */
    @Transactional
    public void hold(UUID walletId, long amount) {
        change(walletId, 0, amount);
    }

    @Transactional
    public void releaseHold(UUID walletId, long amount) {
        change(walletId, 0, -amount);
    }

    /** Ends a hold and charges the real cost in one update, so the freed credits cannot be taken in between. */
    @Transactional
    public void captureHold(UUID walletId, UUID reservationId, long held, long cost) {
        move(walletId, LedgerEntry.Type.CAPTURE, -cost, -held, reservationId, null, null, null);
    }

    /** Corrections may reverse an entry completely, but only once. Otherwise one charge could be refunded twice. */
    private void requireWithinEntry(UUID walletId, long entryId, long amount) {
        long original = ledger.findByWalletIdAndId(walletId, entryId)
                .orElseThrow(() -> Problems.invalidRequest("correctsEntryId is not an entry of this wallet.")).getAmount();
        long remaining = original + ledger.sumOfCorrections(entryId) + amount;
        if (Long.signum(amount) != Long.signum(original) && Long.signum(remaining) == -Long.signum(original)) {
            throw Problems.correctionExceedsEntry();
        }
    }

    /** An update that changes nothing locks the wallet until the transaction ends. */
    private void lock(UUID walletId) {
        if (wallets.change(walletId, 0, 0) == 0) {
            throw Problems.walletNotFound();
        }
    }

    /** The only place that changes a balance: the update and its ledger entry always commit together. */
    private TransactionResponse move(UUID walletId, LedgerEntry.Type type, long amount, long reservedChange,
            UUID reservationId, String stripeSessionId, Long correctsEntryId, String reason) {
        change(walletId, amount, reservedChange);
        long balanceAfter = wallets.findById(walletId).orElseThrow().getBalance();
        return TransactionResponse.of(ledger.save(
                new LedgerEntry(walletId, type, amount, balanceAfter, reservationId,
                stripeSessionId, correctsEntryId, reason)));
    }

    private void change(UUID walletId, long balanceChange, long reservedChange) {
        if (wallets.change(walletId, balanceChange, reservedChange) == 0) {
            throw Problems.insufficientCredits();
        }
    }
}
