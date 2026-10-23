package com.eventbooking.repository;

import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment,Long> {
    Optional<Payment> findByProviderOrderId(String providerOrderId);

    Optional<Payment> findFirstByBookingIdAndStatusOrderByIdDesc(Long bookingId, PaymentStatus status);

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
