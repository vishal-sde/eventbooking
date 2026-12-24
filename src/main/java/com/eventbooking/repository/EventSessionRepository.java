package com.eventbooking.repository;

import com.eventbooking.entity.EventSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface EventSessionRepository extends JpaRepository<EventSession, Long> {

    List<EventSession> findByEventIdOrderByPositionAscIdAsc(Long eventId);

    List<EventSession> findByEventIdInOrderByPositionAscIdAsc(Collection<Long> eventIds);

    boolean existsByEventId(Long eventId);

    /** Takes n seats if (and only if) they are still free. Returns 0 when the sub-event is full. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update EventSession s set s.availableSeats = s.availableSeats - :n
             where s.id = :id and s.eventId = :eventId and s.availableSeats >= :n""")
    int reserve(@Param("id") Long id, @Param("eventId") Long eventId, @Param("n") int n);

    /** Gives n seats back to each sub-event, never above its total. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update EventSession s set s.availableSeats = least(s.totalSeats, s.availableSeats + :n)
             where s.id in :ids""")
    int release(@Param("ids") Collection<Long> ids, @Param("n") int n);
}
