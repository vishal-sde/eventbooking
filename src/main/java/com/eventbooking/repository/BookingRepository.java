package com.eventbooking.repository;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;

public interface BookingRepository extends JpaRepository<Booking,Long> {
   Optional<Booking> findByBookingRef(String ref);
   @Lock(LockModeType.PESSIMISTIC_WRITE)
   @Query("select b from Booking b where b.bookingRef = :ref")
   Optional<Booking> findByBookingRefForUpdate(@Param("ref") String ref);
   Optional<Booking> findByUserIdAndEventIdAndStatus(Long userId, Long eventId, BookingStatus status);
   List<Booking> findByUserIdOrderByBookedAtDesc(Long userId);
   List<Booking> findAllByOrderByBookedAtDesc();
   List<Booking> findByEventIdAndStatus(Long eventId, BookingStatus status);
   @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.status in( 'PENDING','PAYMENT_PENDING') AND b.expiresAt < :now")
   List<Booking> findExpiredPendingBookings(@Param("now")LocalDateTime now);
   @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.bookingRef = :ref")
   Optional<Booking> findByBookingRefWithDetails(@Param("ref") String ref);
   @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.id IN :ids")
   List<Booking> findAllByIdWithDetails(@Param("ids") java.util.Collection<Long> ids);
    @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.user.id = :userId ORDER BY b.bookedAt DESC")
    List<Booking> findByUserIdWithDetails(@Param("userId") Long userId);

    /** Sets the certificate ID only if none is set yet, so two requests can't give one booking two IDs. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Booking b set b.certificateCode = :code where b.id = :id and b.certificateCode is null")
    int assignCertificateCode(@Param("id") Long id, @Param("code") String code);

    boolean existsByCertificateCode(String code);

    @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.certificateCode = :code")
    Optional<Booking> findByCertificateCode(@Param("code") String code);

    @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event WHERE b.id = :id")
    Optional<Booking> findByIdWithDetails(@Param("id") Long id);

    // A deleted account's certificates stop verifying: the IDs and awards go with it.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Booking b set b.certificateCode = null where b.user.id = :userId")
    int clearCertificateCodesForUser(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "DELETE a FROM awards a JOIN bookings b ON a.booking_id = b.id WHERE b.user_id = :userId", nativeQuery = true)
    int deleteAwardsForUser(@Param("userId") Long userId);

    // Registration answers are personal data; they go when the account is deleted.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Booking b set b.answers = null where b.user.id = :userId")
    int clearAnswersForUser(@Param("userId") Long userId);
    @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event ORDER BY b.bookedAt DESC")
    List<Booking> findAllWithDetails();
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.CANCELLED,
           b.cancelledAt = :now
     where b.id = :id
       and b.status in (com.eventbooking.entity.BookingStatus.PENDING,
                        com.eventbooking.entity.BookingStatus.PAYMENT_PENDING,
                        com.eventbooking.entity.BookingStatus.CONFIRMED)
       and b.checkedInAt is null
    """)
    int claimForCancel(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.CANCELLED,
           b.cancelledAt = :now
     where b.id = :id
       and b.status in (com.eventbooking.entity.BookingStatus.PENDING,
                        com.eventbooking.entity.BookingStatus.PAYMENT_PENDING)
       and b.expiresAt < :now
    """)
    int claimForExpiry(@Param("id") Long id, @Param("now") LocalDateTime now);

    boolean existsByUserIdAndEventIdAndStatusIn(Long userId, Long eventId,
                                                java.util.Collection<BookingStatus> statuses);
    // Atomic confirm: succeeds only if still active AND not expired. Closes the race with the expiry job.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.CONFIRMED,
           b.expiresAt = null
     where b.id = :id
       and b.status in (com.eventbooking.entity.BookingStatus.PENDING,
                        com.eventbooking.entity.BookingStatus.PAYMENT_PENDING)
       and b.expiresAt > :now
    """)
    int confirmIfActive(@Param("id") Long id, @Param("now") LocalDateTime now);

    // Used when an event is cancelled: every live booking of that event is cancelled in one statement.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.CANCELLED,
           b.cancelledAt = :now
     where b.event.id = :eventId
       and b.status in (com.eventbooking.entity.BookingStatus.PENDING,
                        com.eventbooking.entity.BookingStatus.PAYMENT_PENDING,
                        com.eventbooking.entity.BookingStatus.CONFIRMED,
                        com.eventbooking.entity.BookingStatus.APPLIED)
    """)
    int cancelActiveForEvent(@Param("eventId") Long eventId, @Param("now") LocalDateTime now);

    // PENDING -> PAYMENT_PENDING, extending the seat hold once. Fails if expired or not PENDING.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.PAYMENT_PENDING,
           b.expiresAt = :newExpiry
     where b.id = :id
       and b.status = com.eventbooking.entity.BookingStatus.PENDING
       and b.expiresAt > :now
    """)
    int beginPayment(@Param("id") Long id, @Param("now") LocalDateTime now,
                     @Param("newExpiry") LocalDateTime newExpiry);

    // Payment received: confirm if the booking still holds its seats. Deliberately has NO
// expiry check: if we took the money and the expiry job hasn't released the seats yet,
// the customer keeps their booking. The status condition is what protects against the job.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = com.eventbooking.entity.BookingStatus.CONFIRMED,
           b.expiresAt = null
     where b.id = :id
       and b.status in (com.eventbooking.entity.BookingStatus.PENDING,
                        com.eventbooking.entity.BookingStatus.PAYMENT_PENDING)
    """)
    int confirmPaid(@Param("id") Long id);

    /** Admits a booking exactly once. Returns 0 if it is not CONFIRMED or was already checked in. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.checkedInAt = :now,
           b.checkedInBy = :by
     where b.id = :id
       and b.status = com.eventbooking.entity.BookingStatus.CONFIRMED
       and b.checkedInAt is null
    """)
    int markCheckedIn(@Param("id") Long id, @Param("now") LocalDateTime now, @Param("by") Long by);

    /**
     * Locking read. Under MySQL's REPEATABLE READ a plain re-read inside the same transaction can
     * return the stale snapshot; FOR UPDATE always reads the latest committed row.
     */
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findByIdLocked(@Param("id") Long id);

    @Query("""
    SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event
     WHERE b.event.id = :eventId
       AND b.status = com.eventbooking.entity.BookingStatus.CONFIRMED
     ORDER BY b.user.name ASC
    """)
    List<Booking> findConfirmedForEvent(@Param("eventId") Long eventId);

    /** Confirmed bookings for approved events starting inside the window that have not been reminded yet. */
    @Query("""
    SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event e
     WHERE b.status = com.eventbooking.entity.BookingStatus.CONFIRMED
       AND b.reminderSentAt IS NULL
       AND e.approvalStatus = com.eventbooking.entity.ApprovalStatus.APPROVED
       AND e.status IN (com.eventbooking.entity.Status.UPCOMING, com.eventbooking.entity.Status.SOLD_OUT)
       AND e.eventDate > :from AND e.eventDate <= :to
     ORDER BY e.eventDate ASC
    """)
    List<Booking> findDueForReminder(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                     org.springframework.data.domain.Pageable page);

    /** Claims a booking for its reminder exactly once, even with several app instances running. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b set b.reminderSentAt = :now
     where b.id = :id and b.reminderSentAt is null
    """)
    int markReminderSent(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * Moves an APPLIED registration to CONFIRMED, DECLINED or CANCELLED (withdrawn) exactly once.
     * Returns 0 if it was already decided or withdrawn.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Booking b
       set b.status = :to,
           b.cancelledAt = :cancelledAt
     where b.id = :id
       and b.status = com.eventbooking.entity.BookingStatus.APPLIED
    """)
    int decideApplication(@Param("id") Long id, @Param("to") BookingStatus to,
                          @Param("cancelledAt") LocalDateTime cancelledAt);

    /** Registrations of an event in the given statuses, oldest first. */
    @Query("""
    SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.event
     WHERE b.event.id = :eventId AND b.status IN :statuses
     ORDER BY b.bookedAt ASC
    """)
    List<Booking> findForEventInStatuses(@Param("eventId") Long eventId,
                                         @Param("statuses") java.util.Collection<BookingStatus> statuses);
}
