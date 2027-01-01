package com.usagewallet.wallet;

import java.time.Instant;
import java.util.UUID;

record TransactionResponse(long id, LedgerEntry.Type type, long amount, long balanceAfter, UUID reservationId,
        Long correctsEntryId, String reason, Instant createdAt) {

    static TransactionResponse of(LedgerEntry entry) {
        return new TransactionResponse(entry.getId(), entry.getType(), entry.getAmount(), entry.getBalanceAfter(),
                entry.getReservationId(), entry.getCorrectsEntryId(), entry.getReason(), entry.getCreatedAt());
    }
}
