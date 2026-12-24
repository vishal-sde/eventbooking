package com.eventbooking.repository;

import com.eventbooking.entity.Payout;
import com.eventbooking.entity.PayoutStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface PayoutRepository extends JpaRepository<Payout, Long> {
    List<Payout> findByOrganizerIdOrderByCreatedAtDesc(Long organizerId);

    List<Payout> findAllByOrderByCreatedAtDesc();

    List<Payout> findByStatusOrderByCreatedAtDesc(PayoutStatus status);

    boolean existsByOrganizerIdAndStatus(Long organizerId, PayoutStatus status);

    /** PENDING -> PAID, once. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update Payout p set p.status = com.eventbooking.entity.PayoutStatus.PAID,
               p.reference = :reference, p.notes = :notes, p.paidAt = :now, p.destinationEncrypted = null
         where p.id = :id and p.status = com.eventbooking.entity.PayoutStatus.PENDING
        """)
    int markPaid(@Param("id") Long id, @Param("reference") String reference,
                 @Param("notes") String notes, @Param("now") LocalDateTime now);

    /** PENDING -> CANCELLED, once. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update Payout p set p.status = com.eventbooking.entity.PayoutStatus.CANCELLED, p.cancelledAt = :now,
               p.destinationEncrypted = null
         where p.id = :id and p.status = com.eventbooking.entity.PayoutStatus.PENDING
        """)
    int markCancelled(@Param("id") Long id, @Param("now") LocalDateTime now);
}
