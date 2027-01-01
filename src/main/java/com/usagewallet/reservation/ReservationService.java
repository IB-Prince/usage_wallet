package com.usagewallet.reservation;

import java.util.UUID;

import com.usagewallet.error.Problems;
import com.usagewallet.wallet.WalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Closing a reservation always locks the reservation row before the wallet row, which prevents deadlocks. */
@Service
class ReservationService {

    private final ReservationRepository reservations;
    private final WalletService wallets;

    ReservationService(ReservationRepository reservations, WalletService wallets) {
        this.reservations = reservations;
        this.wallets = wallets;
    }

    @Transactional
    ReservationResponse reserve(UUID walletId, long amount, int expiresInSeconds) {
        wallets.hold(walletId, amount);
        UUID id = UUID.randomUUID();
        reservations.insert(id, walletId, amount, expiresInSeconds);
        return ReservationResponse.of(find(walletId, id));
    }

    @Transactional
    ReservationResponse capture(UUID walletId, UUID id, long cost) {
        long held = find(walletId, id).getAmount();
        if (cost > held) {
            throw Problems.captureExceedsReservation();
        }
        if (reservations.capture(id, cost) == 0) {
            throw Problems.reservationClosed();
        }
        wallets.captureHold(walletId, id, held, cost);
        return ReservationResponse.of(find(walletId, id));
    }

    @Transactional
    ReservationResponse release(UUID walletId, UUID id) {
        long held = find(walletId, id).getAmount();
        if (reservations.release(id) == 0) {
            throw Problems.reservationClosed();
        }
        wallets.releaseHold(walletId, held);
        return ReservationResponse.of(find(walletId, id));
    }

    /** Returns false if the reservation was closed in the meantime. */
    @Transactional
    boolean expire(UUID id) {
        Reservation reservation = reservations.findById(id).orElseThrow();
        if (reservations.expire(id) == 0) {
            return false;
        }
        wallets.releaseHold(reservation.getWalletId(), reservation.getAmount());
        return true;
    }

    private Reservation find(UUID walletId, UUID id) {
        return reservations.findByWalletIdAndId(walletId, id).orElseThrow(Problems::reservationNotFound);
    }
}
