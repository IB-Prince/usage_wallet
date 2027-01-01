package com.usagewallet.reservation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Each closing update requires status HELD, so only one of capture, release and expiry can win. */
interface ReservationRepository extends Repository<Reservation, UUID> {

    Optional<Reservation> findById(UUID id);

    Optional<Reservation> findByWalletIdAndId(UUID walletId, UUID id);

    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO reservation (id, wallet_id, amount, expires_at)
            VALUES (:id, :walletId, :amount, now() + :seconds * interval '1 second')""")
    void insert(UUID id, UUID walletId, long amount, int seconds);

    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE reservation SET status = 'CAPTURED', captured_amount = :cost
            WHERE id = :id AND status = 'HELD' AND expires_at > now()""")
    int capture(UUID id, long cost);

    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE reservation SET status = 'RELEASED' WHERE id = :id AND status = 'HELD'")
    int release(UUID id);

    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE reservation SET status = 'EXPIRED'
            WHERE id = :id AND status = 'HELD' AND expires_at <= now()""")
    int expire(UUID id);

    @Query("SELECT r.id FROM Reservation r WHERE r.status = HELD AND r.expiresAt <= instant ORDER BY r.expiresAt")
    List<UUID> findOverdue(Limit limit);
}
