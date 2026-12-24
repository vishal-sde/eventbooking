package com.eventbooking.repository;

import com.eventbooking.entity.Category;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import org.springframework.security.core.parameters.P;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long> {


    @Query("""
            SELECT e FROM Event e
            WHERE e.approvalStatus = com.eventbooking.entity.ApprovalStatus.APPROVED
              AND (:search IS NULL
                   OR LOWER(e.name) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(e.venue) LIKE LOWER(CONCAT('%', :search, '%'))
                   OR LOWER(e.city) LIKE LOWER(CONCAT('%', :search, '%')))
              AND (:status IS NULL OR e.status = :status)
              AND (:minSeats IS NULL OR e.availableSeats >= :minSeats)
              AND (:category IS NULL OR e.category = :category)
              AND (:city IS NULL OR LOWER(e.city) = LOWER(:city))
              AND (:minPrice IS NULL OR e.ticketPrice >= :minPrice)
              AND (:maxPrice IS NULL OR e.ticketPrice <= :maxPrice)
              AND (:dateFrom IS NULL OR e.eventDate >= :dateFrom)
            """)
    Page<Event> search(
            @Param("search") String search,
            @Param("status") Status status,
            @Param("minSeats") Integer minSeats,
            @Param("category") Category category,
            @Param("city") String city,
            @Param("minPrice") BigDecimal minPrice,
            @Param("maxPrice") BigDecimal maxPrice,
            @Param("dateFrom") LocalDateTime dateFrom,
            Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Event e WHERE e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") Long id);

    // Cities with something coming up, busiest first, for the city picker.
    @Query("""
    select e.city, count(e) from Event e
     where e.approvalStatus = com.eventbooking.entity.ApprovalStatus.APPROVED
       and e.eventDate > :now
       and e.status in (com.eventbooking.entity.Status.UPCOMING, com.eventbooking.entity.Status.SOLD_OUT)
       and e.city is not null and e.city <> ''
     group by e.city
     order by count(e) desc, e.city asc
    """)
    java.util.List<Object[]> upcomingCities(@Param("now") LocalDateTime now);

    // Events this organizer still has to run: blocks deleting their account.
    @Query("""
    select count(e) from Event e
     where e.organizerId = :organizerId
       and e.eventDate > :now
       and e.status in (com.eventbooking.entity.Status.UPCOMING, com.eventbooking.entity.Status.SOLD_OUT)
    """)
    long countUpcomingForOrganizer(@Param("organizerId") Long organizerId, @Param("now") LocalDateTime now);

    @Query("""
            SELECT e FROM Event e
            WHERE e.status IN (com.eventbooking.entity.Status.UPCOMING, com.eventbooking.entity.Status.SOLD_OUT)
              AND e.eventDate <= :now
            """)
    java.util.List<Event> findPastEventsStillOpen(@Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true,flushAutomatically = true)
    @Query("""
            update Event e
            set e.availableSeats = e.availableSeats - :n,
                       e.version = e.version + 1,
                       e.updatedAt = :now
                 where e.id = :id
                   and e.status = com.eventbooking.entity.Status.UPCOMING
                   and e.approvalStatus = com.eventbooking.entity.ApprovalStatus.APPROVED
                   and e.availableSeats >= :n
            """)
    int reserveSeats(@Param("id") Long id,@Param("n") int n,@Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true,flushAutomatically = true)
    @Query("""
            update Event e
                   set e.availableSeats = least(e.totalSeats, e.availableSeats + :n),
                       e.status = case when e.status = com.eventbooking.entity.Status.SOLD_OUT
                                       then com.eventbooking.entity.Status.UPCOMING
                                       else e.status end,
                       e.version = e.version + 1,
                       e.updatedAt = :now
                 where e.id = :id
            """)
    int releaseSeats(@Param("id") Long id,@Param("n") int n,@Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    update Event e
       set e.status = com.eventbooking.entity.Status.SOLD_OUT,
           e.version = e.version + 1,
           e.updatedAt = :now
     where e.id = :id
       and e.availableSeats = 0
       and e.status = com.eventbooking.entity.Status.UPCOMING
    """)
    int markSoldOutIfEmpty(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** Events for the organizer / moderation screens; either filter may be null. */
    @Query("""
            SELECT e FROM Event e
            WHERE (:organizerId IS NULL OR e.organizerId = :organizerId)
              AND (:approval IS NULL OR e.approvalStatus = :approval)
            """)
    Page<Event> findManaged(@Param("organizerId") Long organizerId,
                            @Param("approval") com.eventbooking.entity.ApprovalStatus approval,
                            Pageable pageable);

    /** Approved events that are still ahead, for the sitemap. */
    @Query("""
            SELECT e FROM Event e
            WHERE e.approvalStatus = com.eventbooking.entity.ApprovalStatus.APPROVED
              AND e.status IN (com.eventbooking.entity.Status.UPCOMING, com.eventbooking.entity.Status.SOLD_OUT)
              AND e.eventDate > :now
            """)
    java.util.List<Event> findPublicUpcoming(@Param("now") LocalDateTime now, Pageable pageable);

    long countByOrganizerIdAndApprovalStatus(Long organizerId, com.eventbooking.entity.ApprovalStatus approval);
}
