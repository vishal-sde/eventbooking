package com.eventbooking.repository;

import com.eventbooking.entity.Award;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AwardRepository extends JpaRepository<Award, Long> {

    List<Award> findByEventIdOrderByCreatedAtAscIdAsc(Long eventId);

    List<Award> findByBookingIdOrderByCreatedAtAscIdAsc(Long bookingId);

    List<Award> findByBookingIdIn(Collection<Long> bookingIds);

    Optional<Award> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByBookingIdAndTitle(Long bookingId, String title);

    long countByEventId(Long eventId);
}
