package com.usagewallet.wallet;

import java.time.Instant;

record TransactionResponse(long id, LedgerEntry.Type type, long amount, long balanceAfter, Long correctsEntryId,
        String reason, Instant createdAt) {

    static TransactionResponse of(LedgerEntry entry) {
        return new TransactionResponse(entry.getId(), entry.getType(), entry.getAmount(), entry.getBalanceAfter(),
                entry.getCorrectsEntryId(), entry.getReason(), entry.getCreatedAt());
    }
}
