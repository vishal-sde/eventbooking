package com.eventbooking.service;

import com.eventbooking.dto.SubEventDto;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.EventSession;
import com.eventbooking.exception.SeatsUnavailableException;
import com.eventbooking.repository.EventSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Sub-events of a fest: saving them with the event, choosing them when booking, and their seats.
 *
 * Concurrency: every booking change for an event already runs under that event's lock, and
 * each seat change here is a single conditional UPDATE ("take n seats if n are free"), so no
 * sub-event can be oversold. Seats are taken in id order inside the booking's transaction;
 * if any sub-event is full the whole booking rolls back.
 */
@Service
@RequiredArgsConstructor
public class SubEventService {

    public static final int MAX_SUB_EVENTS = 20;

    private final EventSessionRepository sessionRepository;
    private final JdbcClient jdbc;

    /** What a booking chose: the sub-events (sorted by id), their total price per seat and names. */
    public record Selection(List<EventSession> sessions, BigDecimal pricePerSeat, String names) {
        public static final Selection NONE = new Selection(List.of(), BigDecimal.ZERO, null);

        public List<Long> ids() {
            return sessions.stream().map(EventSession::getId).toList();
        }
    }

    public List<EventSession> forEvent(Long eventId) {
        return sessionRepository.findByEventIdOrderByPositionAscIdAsc(eventId);
    }

    public boolean hasSubEvents(Long eventId) {
        return sessionRepository.existsByEventId(eventId);
    }

    /** Sub-events of many events at once, for lists of events. */
    public Map<Long, List<SubEventDto.Response>> responsesFor(Collection<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        return sessionRepository.findByEventIdInOrderByPositionAscIdAsc(eventIds).stream()
                .collect(Collectors.groupingBy(EventSession::getEventId, LinkedHashMap::new,
                        Collectors.mapping(SubEventDto.Response::from, Collectors.toList())));
    }

    /** The highest sub-event price, to tell whether an event sells paid tickets. */
    public static BigDecimal maxPrice(List<SubEventDto.Request> requests) {
        return requests == null ? BigDecimal.ZERO : requests.stream().map(SubEventDto.Request::price)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    public BigDecimal maxPrice(Long eventId) {
        return forEvent(eventId).stream().map(EventSession::getPrice).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    /**
     * A text that changes whenever what visitors read about the sub-events changes (names,
     * descriptions, times, added or removed ones). Prices and seat counts are left out: changing
     * those doesn't need a new review.
     */
    public String contentSignature(Long eventId) {
        return forEvent(eventId).stream()
                .map(s -> s.getId() + "|" + s.getName() + "|" + Objects.toString(s.getDescription(), "")
                        + "|" + Objects.toString(s.getStartsAt(), ""))
                .collect(Collectors.joining("\n"));
    }

    /**
     * Makes the event's sub-events match the request. Existing ones (by id) are updated, new ones
     * added, missing ones removed. A sub-event that has bookings can't be removed, and its seats
     * can't drop below what is already booked.
     */
    public void save(Event event, List<SubEventDto.Request> requests, LocalDateTime now) {
        if (requests == null) {
            return;   // update without the field: keep the current sub-events
        }
        if (requests.size() > MAX_SUB_EVENTS) {
            throw new IllegalArgumentException("An event can have at most " + MAX_SUB_EVENTS + " sub-events");
        }
        Set<String> names = new HashSet<>();
        for (SubEventDto.Request r : requests) {
            if (!names.add(r.name().trim().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Two sub-events are called \"" + r.name().trim() + "\". Give each a different name.");
            }
            if (r.startsAt() != null && r.startsAt().isAfter(event.getEventDate().plusDays(14))) {
                throw new IllegalArgumentException("\"" + r.name().trim() + "\" starts more than two weeks after the event date");
            }
        }
        Map<Long, EventSession> existing = forEvent(event.getId()).stream()
                .collect(Collectors.toMap(EventSession::getId, s -> s));
        Set<Long> kept = new HashSet<>();
        int position = 0;
        for (SubEventDto.Request r : requests) {
            EventSession session;
            if (r.id() != null) {
                session = existing.get(r.id());
                if (session == null) {
                    throw new IllegalArgumentException("Sub-event " + r.id() + " doesn't belong to this event");
                }
                int booked = session.getTotalSeats() - session.getAvailableSeats();
                if (r.totalSeats() < booked) {
                    throw new IllegalArgumentException("\"" + session.getName() + "\" already has " + booked
                            + " seats booked, so its limit can't go below that");
                }
                session.setAvailableSeats(r.totalSeats() - booked);
                kept.add(r.id());
            } else {
                session = EventSession.builder().eventId(event.getId()).availableSeats(r.totalSeats()).build();
            }
            session.setName(r.name().trim());
            session.setDescription(r.description() == null || r.description().isBlank() ? null : r.description().trim());
            session.setPrice(r.price());
            session.setTotalSeats(r.totalSeats());
            session.setStartsAt(r.startsAt());
            session.setPosition(position++);
            sessionRepository.save(session);
        }
        for (EventSession gone : existing.values()) {
            if (kept.contains(gone.getId())) {
                continue;
            }
            Long bookings = jdbc.sql("SELECT COUNT(*) FROM booking_sessions WHERE session_id = ?")
                    .param(gone.getId()).query(Long.class).single();
            if (bookings > 0) {
                throw new IllegalStateException("\"" + gone.getName() + "\" has registrations, so it can't be removed. "
                        + "Set its seats to what's booked instead.");
            }
            sessionRepository.delete(gone);
        }
    }

    /**
     * Checks what a booking chose. An event with sub-events needs at least one; an event without
     * them takes none.
     */
    public Selection choose(Event event, List<Long> chosenIds) {
        List<EventSession> sessions = forEvent(event.getId());
        List<Long> ids = chosenIds == null ? List.of() : chosenIds.stream().filter(Objects::nonNull).distinct().toList();
        if (sessions.isEmpty()) {
            if (!ids.isEmpty()) {
                throw new IllegalArgumentException("This event has no sub-events to choose from");
            }
            return Selection.NONE;
        }
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one sub-event to register for");
        }
        Map<Long, EventSession> byId = sessions.stream().collect(Collectors.toMap(EventSession::getId, s -> s));
        List<EventSession> chosen = new ArrayList<>();
        for (Long id : ids) {
            EventSession s = byId.get(id);
            if (s == null) {
                throw new IllegalArgumentException("That sub-event isn't part of this event");
            }
            chosen.add(s);
        }
        chosen.sort(Comparator.comparing(EventSession::getId));
        BigDecimal price = chosen.stream().map(EventSession::getPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Names in the order the organizer listed them, for tickets and exports.
        String names = chosen.stream().sorted(Comparator.comparing(EventSession::getPosition))
                .map(EventSession::getName).collect(Collectors.joining(", "));
        return new Selection(List.copyOf(chosen), price, names.length() > 1000 ? names.substring(0, 997) + "..." : names);
    }

    /**
     * Takes n seats in each chosen sub-event, all or nothing. On failure the seats already taken
     * are given back and the full sub-event is named.
     */
    public void reserve(Long eventId, List<EventSession> sessions, int n) {
        List<Long> taken = new ArrayList<>();
        for (EventSession s : sessions) {
            if (sessionRepository.reserve(s.getId(), eventId, n) == 0) {
                if (!taken.isEmpty()) {
                    sessionRepository.release(taken, n);
                }
                throw new SeatsUnavailableException("\"" + s.getName() + "\" is full");
            }
            taken.add(s.getId());
        }
    }

    public void link(Long bookingId, List<Long> sessionIds) {
        for (Long sessionId : sessionIds) {
            jdbc.sql("INSERT INTO booking_sessions (booking_id, session_id) VALUES (?, ?)")
                    .params(bookingId, sessionId).update();
        }
    }

    public List<Long> sessionIdsOf(Long bookingId) {
        return jdbc.sql("SELECT session_id FROM booking_sessions WHERE booking_id = ? ORDER BY session_id")
                .param(bookingId).query(Long.class).list();
    }

    /** Bookings (by id) that include this sub-event, for filtering an export. */
    public Set<Long> bookingIdsWith(Long sessionId) {
        return new HashSet<>(jdbc.sql("SELECT booking_id FROM booking_sessions WHERE session_id = ?")
                .param(sessionId).query(Long.class).list());
    }

    /** Takes the seats of a booking that was saved without them (an application being approved). */
    public boolean tryReserveFor(Long bookingId, Long eventId, int n) {
        List<Long> ids = sessionIdsOf(bookingId);
        List<EventSession> sessions = sessionRepository.findAllById(ids).stream()
                .sorted(Comparator.comparing(EventSession::getId)).toList();
        try {
            reserve(eventId, sessions, n);
            return true;
        } catch (SeatsUnavailableException full) {
            return false;
        }
    }

    /** Gives back the sub-event seats of a cancelled or expired booking. */
    public void releaseFor(Long bookingId, int n) {
        List<Long> ids = sessionIdsOf(bookingId);
        if (!ids.isEmpty()) {
            sessionRepository.release(ids, n);
        }
    }
}
