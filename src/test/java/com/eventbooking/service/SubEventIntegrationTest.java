package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.SubEventDto;
import com.eventbooking.entity.*;
import com.eventbooking.exception.SeatsUnavailableException;
import com.eventbooking.job.BookingExpiryJob;
import com.eventbooking.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A fest with sub-events, on real MySQL and Redis: prices, per-sub-event seat limits, all-or-
 * nothing booking, seats given back on cancel and expiry, concurrent booking of the last seats,
 * the organizer's edit rules and the per-sub-event export.
 *
 * The fest: entry fee Rs 50, 100 fest seats. Quiz free / 2 seats, Workshop Rs 200 / 5 seats,
 * Paper presentation Rs 100 / 10 seats.
 */
class SubEventIntegrationTest extends AbstractIntegrationTest {

    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private CheckInService checkInService;
    @Autowired private BookingExpiryJob expiryJob;
    @Autowired private EventRepository eventRepository;
    @Autowired private EventSessionRepository sessionRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcClient jdbc;

    private User organizer;
    private final List<User> people = new ArrayList<>();
    private Long festId;
    private Map<String, Long> ids;

    @BeforeEach
    void setUp() {
        organizer = user("host", Role.ORGANIZER);
        EventDto.Response fest = eventService.create(EventDto.CreateRequest.builder()
                .name("Technova 2027").venue("Main Block").city("Coimbatore")
                .eventDate(LocalDateTime.now().plusDays(10)).totalSeats(100)
                .ticketPrice(new BigDecimal("50.00"))
                .subEvents(List.of(
                        sub(null, "Quiz", "0.00", 2),
                        sub(null, "Workshop", "200.00", 5),
                        sub(null, "Paper presentation", "100.00", 10)))
                .build(), Actor.admin(organizer.getId()));   // admin-created: approved at once
        festId = fest.getId();
        ids = fest.getSubEvents().stream().collect(Collectors.toMap(SubEventDto.Response::name, SubEventDto.Response::id));
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        bookingRepository.deleteAll();
        eventRepository.deleteById(festId);   // sub-events go with it
        people.forEach(u -> userRepository.deleteById(u.getId()));
        userRepository.deleteById(organizer.getId());
    }

    @Test
    @DisplayName("the event comes back with its sub-events in the organizer's order")
    void festHasItsSubEvents() {
        EventDto.Response fest = eventService.get(festId, null);
        assertThat(fest.getSubEvents()).extracting(SubEventDto.Response::name)
                .containsExactly("Quiz", "Workshop", "Paper presentation");
        assertThat(fest.getSubEvents()).extracting(SubEventDto.Response::availableSeats).containsExactly(2, 5, 10);
    }

    @Test
    @DisplayName("price is the entry fee plus the chosen sub-events, and each chosen one loses a seat")
    void bookingTwoSubEvents() {
        BookingDto.Response booking = book(user("asha", Role.USER), 1, "Workshop", "Paper presentation");

        assertThat(booking.getTotalAmount()).isEqualByComparingTo("350.00");   // 50 + 200 + 100
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);      // paid: waits for payment
        assertThat(booking.getSubEvents()).isEqualTo("Workshop, Paper presentation");
        assertThat(seats()).containsEntry("Quiz", 2).containsEntry("Workshop", 4).containsEntry("Paper presentation", 9);
        assertThat(eventRepository.findById(festId).orElseThrow().getAvailableSeats()).isEqualTo(99);
    }

    @Test
    @DisplayName("a fest booking must choose at least one of its own sub-events")
    void choiceIsChecked() {
        User asha = user("asha", Role.USER);
        assertThatThrownBy(() -> book(asha, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least one");
        assertThatThrownBy(() -> bookIds(asha, 1, List.of(999_999L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("isn't part of this event");
    }

    @Test
    @DisplayName("when one chosen sub-event is full, nothing is booked and no seat is taken anywhere")
    void fullSubEventRollsBackTheWholeBooking() {
        book(user("a", Role.USER), 1, "Quiz");
        book(user("b", Role.USER), 1, "Quiz");   // Quiz is now full

        User late = user("late", Role.USER);
        assertThatThrownBy(() -> book(late, 1, "Workshop", "Quiz"))
                .isInstanceOf(SeatsUnavailableException.class).hasMessageContaining("Quiz");

        assertThat(seats()).containsEntry("Quiz", 0).containsEntry("Workshop", 5);   // workshop seat given back
        assertThat(eventRepository.findById(festId).orElseThrow().getAvailableSeats()).isEqualTo(98);
        assertThat(bookingRepository.findAll()).hasSize(2);
    }

    @Test
    @DisplayName("cancelling gives the sub-event seats back")
    void cancelReleasesSubEventSeats() {
        // The quiz is free, but the fest's ₹50 entry fee still has to be paid: 2 × 50 = ₹100, held unpaid.
        User asha = user("asha", Role.USER);
        BookingDto.Response quiz = book(asha, 2, "Quiz");
        assertThat(quiz.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(quiz.getTotalAmount()).isEqualByComparingTo("100");
        assertThat(seats()).containsEntry("Quiz", 0);

        signIn(asha);   // cancelling checks that it's your own booking
        bookingService.cancel(quiz.getBookingRef());

        assertThat(seats()).containsEntry("Quiz", 2);
    }

    @Test
    @DisplayName("an unpaid booking that expires gives its sub-event seats back")
    void expiryReleasesSubEventSeats() {
        BookingDto.Response pending = book(user("asha", Role.USER), 1, "Workshop");
        jdbc.sql("UPDATE bookings SET expires_at = ? WHERE booking_ref = ?")
                .params(LocalDateTime.now().minusMinutes(1), pending.getBookingRef()).update();

        expiryJob.releaseExpiredBookings();

        assertThat(seats()).containsEntry("Workshop", 5);
        assertThat(bookingRepository.findByBookingRef(pending.getBookingRef()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    @DisplayName("ten people racing for a 2-seat sub-event: exactly two get in")
    void lastSeatsUnderConcurrency() throws Exception {
        List<User> racers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            racers.add(user("racer" + i, Role.USER));
        }
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (User racer : racers) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    book(racer, 1, "Quiz");
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<Boolean> r : results) {
            if (r.get(60, TimeUnit.SECONDS)) succeeded++;
        }
        pool.shutdown();

        assertThat(succeeded).isEqualTo(2);
        assertThat(seats()).containsEntry("Quiz", 0);
        assertThat(eventRepository.findById(festId).orElseThrow().getAvailableSeats()).isEqualTo(98);
    }

    @Test
    @DisplayName("organizer edits: a sub-event with registrations can't be removed or shrunk below them")
    void editRules() {
        book(user("a", Role.USER), 1, "Quiz");
        Actor owner = Actor.of(organizer.getId());

        assertThatThrownBy(() -> update(owner, List.of(
                sub(ids.get("Workshop"), "Workshop", "200.00", 5),
                sub(ids.get("Paper presentation"), "Paper presentation", "100.00", 10))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Quiz");

        assertThatThrownBy(() -> update(owner, List.of(
                sub(ids.get("Quiz"), "Quiz", "0.00", 2),
                sub(ids.get("Workshop"), "Workshop", "200.00", 5),
                sub(ids.get("Paper presentation"), "Paper presentation", "100.00", 10),
                sub(null, "Workshop", "50.00", 3))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Two sub-events");

        // Shrinking Quiz to exactly what's booked is fine; the free seat disappears.
        EventDto.Response ok = update(owner, List.of(
                sub(ids.get("Quiz"), "Quiz", "0.00", 1),
                sub(ids.get("Workshop"), "Workshop", "250.00", 5),
                sub(ids.get("Paper presentation"), "Paper presentation", "100.00", 10)));
        assertThat(ok.getSubEvents()).filteredOn(s -> s.name().equals("Quiz"))
                .singleElement().satisfies(q -> assertThat(q.availableSeats()).isZero());
        assertThat(ok.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);   // price change: stays live
    }

    @Test
    @DisplayName("renaming a sub-event after approval sends the fest back to review")
    void renamingGoesBackToReview() {
        EventDto.Response edited = update(Actor.of(organizer.getId()), List.of(
                sub(ids.get("Quiz"), "Tech quiz", "0.00", 2),
                sub(ids.get("Workshop"), "Workshop", "200.00", 5),
                sub(ids.get("Paper presentation"), "Paper presentation", "100.00", 10)));

        assertThat(edited.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    @DisplayName("the attendee export has a sub-events column and can be limited to one sub-event")
    void exportPerSubEvent() {
        book(user("asha", Role.USER), 1, "Quiz");
        book(user("ravi", Role.USER), 1, "Quiz", "Paper presentation");
        jdbc.sql("UPDATE bookings SET status = 'CONFIRMED', expires_at = NULL WHERE event_id = ?").param(festId).update();
        Actor owner = Actor.of(organizer.getId());

        String all = checkInService.attendeesCsv(festId, owner);
        assertThat(all).contains("Checked in at,Sub-events").contains("\"Quiz, Paper presentation\"");

        String paper = checkInService.attendeesCsv(festId, owner, ids.get("Paper presentation"));
        assertThat(paper).contains("ravi").doesNotContain("asha");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static SubEventDto.Request sub(Long id, String name, String price, int seats) {
        return new SubEventDto.Request(id, name, null, new BigDecimal(price), seats, null);
    }

    private EventDto.Response update(Actor actor, List<SubEventDto.Request> subEvents) {
        EventDto.Response fest = eventService.get(festId, Actor.admin(organizer.getId()));
        return eventService.update(festId, EventDto.UpdateRequest.builder()
                .name(fest.getName()).venue(fest.getVenue()).city(fest.getCity())
                .eventDate(fest.getEventDate()).ticketPrice(fest.getTicketPrice())
                .subEvents(subEvents).build(), actor);
    }

    private void signIn(User who) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                who.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private BookingDto.Response book(User who, int seats, String... subEventNames) {
        List<Long> chosen = new ArrayList<>();
        for (String name : subEventNames) {
            chosen.add(ids.get(name));
        }
        return bookIds(who, seats, chosen);
    }

    private BookingDto.Response bookIds(User who, int seats, List<Long> chosen) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                who.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        try {
            return bookingService.create(BookingDto.CreateRequest.builder()
                    .userId(who.getId()).eventId(festId).seatsRequired(seats).subEventIds(chosen).build());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Map<String, Integer> seats() {
        return sessionRepository.findByEventIdOrderByPositionAscIdAsc(festId).stream()
                .collect(Collectors.toMap(EventSession::getName, EventSession::getAvailableSeats));
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        User saved = userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("6" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
        if (role == Role.USER) {
            people.add(saved);
        }
        return saved;
    }
}
