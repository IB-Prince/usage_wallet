package com.usagewallet.wallet;

import java.time.Instant;
import java.util.UUID;

record WalletResponse(UUID id, String customerId, long balance, long reserved, long available, Instant createdAt) {

    static WalletResponse of(Wallet wallet) {
        return new WalletResponse(wallet.getId(), wallet.getCustomerId(), wallet.getBalance(), wallet.getReserved(),
                wallet.getBalance() - wallet.getReserved(), wallet.getCreatedAt());
    }
}
