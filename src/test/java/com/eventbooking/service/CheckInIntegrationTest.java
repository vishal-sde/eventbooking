package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.CheckInDto.Outcome;
import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Check-in against real MySQL: the "admit once" rule must hold under simultaneous scans. */
class CheckInIntegrationTest extends AbstractIntegrationTest {

    @Autowired private CheckInService checkInService;
    @Autowired private BookingService bookingService;
    @Autowired private EventService eventService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;

    private User organizer;
    private User attendee;
    private Long eventId;
    private String bookingRef;

    @BeforeEach
    void setUp() {
        long n = System.nanoTime();
        organizer = userRepository.save(user("Org", "org" + n + "@test.com", "6", n, Role.ORGANIZER));
        attendee = userRepository.save(user("Guest", "guest" + n + "@test.com", "8", n, Role.USER));

        // Created as if approved, owned by the organizer.
        eventId = eventService.create(EventDto.CreateRequest.builder()
                .name("Check-in Night").venue("Hall")
                .eventDate(LocalDateTime.now().plusDays(1))
                .totalSeats(50).ticketPrice(BigDecimal.ZERO).build(), Actor.admin(organizer.getId())).getId();

        actAs(attendee.getEmail());
        bookingRef = bookingService.create(BookingDto.CreateRequest.builder()
                .userId(attendee.getId()).eventId(eventId).seatsRequired(2).build()).getBookingRef();
    }

    @AfterEach
    void cleanUp() {
        bookingRepository.deleteAll();
        eventRepository.deleteById(eventId);
        userRepository.deleteById(attendee.getId());
        userRepository.deleteById(organizer.getId());
        SecurityContextHolder.clearContext();
    }

    @Test
    void ticketScansOnceThenReportsAlreadyUsed() {
        String token = checkInService.ticket(bookingRef).token();
        Actor door = Actor.of(organizer.getId());

        CheckInDto.Result first = checkInService.checkIn(eventId, new CheckInDto.Request(token, null), door);
        CheckInDto.Result second = checkInService.checkIn(eventId, new CheckInDto.Request(token, null), door);

        assertThat(first.outcome()).isEqualTo(Outcome.ADMITTED);
        assertThat(second.outcome()).isEqualTo(Outcome.ALREADY_CHECKED_IN);
        var stored = bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow();
        assertThat(stored.getCheckedInAt()).isNotNull();
        assertThat(stored.getCheckedInBy()).isEqualTo(organizer.getId());

        CheckInDto.AttendeeList list = checkInService.attendees(eventId, door);
        assertThat(list.seats()).isEqualTo(2);
        assertThat(list.checkedInSeats()).isEqualTo(2);
    }

    @Test
    void simultaneousScansAdmitExactlyOnce() throws Exception {
        String token = checkInService.ticket(bookingRef).token();
        Actor door = Actor.of(organizer.getId());
        int scanners = 8;
        ExecutorService pool = Executors.newFixedThreadPool(scanners);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> results = new ArrayList<>();
        for (int i = 0; i < scanners; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return checkInService.checkIn(eventId, new CheckInDto.Request(token, null), door).outcome();
            }));
        }
        start.countDown();
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<Outcome> f : results) outcomes.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();

        assertThat(outcomes).filteredOn(o -> o == Outcome.ADMITTED).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o == Outcome.ALREADY_CHECKED_IN).hasSize(scanners - 1);
    }

    @Test
    void usedTicketCannotBeCancelledForTheSeat() {
        String token = checkInService.ticket(bookingRef).token();
        checkInService.checkIn(eventId, new CheckInDto.Request(token, null), Actor.of(organizer.getId()));

        assertThatThrownBy(() -> bookingService.cancel(bookingRef)).isInstanceOf(IllegalStateException.class);
    }

    private static User user(String name, String email, String phonePrefix, long n, Role role) {
        return User.builder().name(name).email(email)
                .phone(phonePrefix + String.format("%09d", n % 1_000_000_000L))
                .password("not-used").role(role).emailVerified(true).build();
    }

    private static void actAs(String email) {
        var auth = new UsernamePasswordAuthenticationToken(email, null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.setContext(new SecurityContextImpl(auth));
    }
}
