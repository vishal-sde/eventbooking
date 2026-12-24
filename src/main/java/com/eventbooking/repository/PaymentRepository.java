package com.eventbooking.repository;

import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment,Long> {
    Optional<Payment> findByProviderOrderId(String providerOrderId);

    Optional<Payment> findFirstByBookingIdAndStatusOrderByIdDesc(Long bookingId, PaymentStatus status);

    /** Orders still waiting for money: reconciliation asks the provider about each. Oldest first. */
    @Query("""
        select p from Payment p
         where p.provider = :provider
           and p.status = com.eventbooking.entity.PaymentStatus.CREATED
           and p.createdAt between :from and :to
         order by p.createdAt asc
        """)
    List<Payment> findOpenOrders(@Param("provider") String provider,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to,
                                 org.springframework.data.domain.Pageable page);

    List<Payment> findTop50ByProviderAndStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            String provider, PaymentStatus status, LocalDateTime before);

    List<Payment> findByStatusInOrderByUpdatedAtDesc(Collection<PaymentStatus> statuses);

    List<Payment> findByCreatedAtBetweenOrderByCreatedAtAsc(LocalDateTime from, LocalDateTime to);

    @Query("""
        select p from Payment p
         where p.status = com.eventbooking.entity.PaymentStatus.SUCCEEDED
           and p.bookingId in (select b.id from Booking b where b.event.id = :eventId)
        """)
    List<Payment> findSucceededForEvent(@Param("eventId") Long eventId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Payment p set p.gatewayFee = :fee where p.id = :id")
    int setGatewayFee(@Param("id") Long id, @Param("fee") java.math.BigDecimal fee);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update Payment p
           set p.status = com.eventbooking.entity.PaymentStatus.SUCCEEDED,
               p.providerPaymentId = :providerPaymentId,
               p.updatedAt = :now
         where p.id = :id
           and p.status = com.eventbooking.entity.PaymentStatus.CREATED
        """)
    int markSucceeded(@Param("id") Long id,
                      @Param("providerPaymentId") String providerPaymentId,
                      @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update Payment p
           set p.status = :to, p.failureReason = :reason, p.updatedAt = :now
         where p.id = :id and p.status = :from
        """)
    int transition(@Param("id") Long id,
                   @Param("from") PaymentStatus from,
                   @Param("to") PaymentStatus to,
                   @Param("reason") String reason,
                   @Param("now") LocalDateTime now);
}
