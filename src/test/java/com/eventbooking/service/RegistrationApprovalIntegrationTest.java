package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.RegistrationDto;
import com.eventbooking.dto.RegistrationDto.Decision;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.Status;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shortlisting against real MySQL and Redis: applications hold no seats; approvals stop at capacity. */
class RegistrationApprovalIntegrationTest extends AbstractIntegrationTest {

    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private RegistrationService registrationService;
    @Autowired private CheckInService checkInService;
    @Autowired private EventRepository eventRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private UserRepository userRepository;

    private final List<User> users = new ArrayList<>();
    private User organizer;
    private Long eventId;

    @BeforeEach
    void setUp() {
        organizer = user("org", Role.ORGANIZER);
        eventId = eventService.create(EventDto.CreateRequest.builder()
                .name("Hackathon shortlist").venue("Lab 1")
                .eventDate(LocalDateTime.now().plusDays(10))
                .totalSeats(2).ticketPrice(BigDecimal.ZERO)
                .requiresApproval(true)
                .build(), Actor.admin(organizer.getId())).getId();
    }

    @AfterEach
    void cleanUp() {
        bookingRepository.deleteAll();
        eventRepository.deleteById(eventId);
        users.forEach(u -> userRepository.deleteById(u.getId()));
        SecurityContextHolder.clearContext();
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        User u = userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("3" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
        users.add(u);
        return u;
    }

    private String apply(String name) {
        User applicant = user(name, Role.USER);
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                applicant.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        BookingDto.Response r = bookingService.create(BookingDto.CreateRequest.builder()
                .userId(applicant.getId()).eventId(eventId).seatsRequired(1).build());
        assertThat(r.getStatus()).isEqualTo(BookingStatus.APPLIED);
        return r.getBookingRef();
    }

    private int seatsLeft() {
        return eventRepository.findById(eventId).orElseThrow().getAvailableSeats();
    }

    @Test
    void approvalsStopAtCapacityAndTheRestCanBeDeclined() {
        String a = apply("asha"), b = apply("bala"), c = apply("chitra");
        assertThat(seatsLeft()).isEqualTo(2);   // applications hold no seats

        Actor door = Actor.of(organizer.getId());
        RegistrationDto.DecisionResult result = registrationService.decide(eventId, Decision.APPROVE, List.of(a, b, c), door);

        assertThat(result.approved()).isEqualTo(2);
        assertThat(result.skipped()).singleElement()
                .satisfies(s -> assertThat(s.reason()).contains("seats"));
        assertThat(seatsLeft()).isZero();
        assertThat(eventRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo(Status.SOLD_OUT);

        String leftOver = result.skipped().get(0).bookingRef();
        assertThat(registrationService.decide(eventId, Decision.DECLINE, List.of(leftOver), door).declined()).isEqualTo(1);

        RegistrationDto.Overview overview = registrationService.overview(eventId, door);
        assertThat(overview.approved()).isEqualTo(2);
        assertThat(overview.declined()).isEqualTo(1);
        assertThat(overview.waiting()).isZero();

        // Approved people are on the door list; the declined one is turned away.
        CheckInDto.Result declinedAtDoor = checkInService.checkIn(eventId, new CheckInDto.Request(null, leftOver), door);
        assertThat(declinedAtDoor.outcome()).isEqualTo(CheckInDto.Outcome.NOT_VALID);
        assertThat(checkInService.attendees(eventId, door).seats()).isEqualTo(2);
    }

    @Test
    void aWithdrawnApplicationCannotBeApprovedAndDecisionsAreOneTime() {
        String a = apply("dev");
        bookingService.cancel(a);   // still signed in as the applicant

        RegistrationDto.DecisionResult result =
                registrationService.decide(eventId, Decision.APPROVE, List.of(a), Actor.of(organizer.getId()));

        assertThat(result.approved()).isZero();
        assertThat(result.skipped()).singleElement().satisfies(s -> assertThat(s.reason()).contains("withdrawn"));
        assertThat(seatsLeft()).isEqualTo(2);
    }

    @Test
    void onlyTheEventsOrganizerDecides() {
        String a = apply("esha");
        Actor stranger = Actor.of(user("other", Role.ORGANIZER).getId());

        assertThatThrownBy(() -> registrationService.decide(eventId, Decision.APPROVE, List.of(a), stranger))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> registrationService.overview(eventId, stranger))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void registeringTwiceIsRefused() {
        User applicant = user("twice", Role.USER);
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                applicant.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        BookingDto.CreateRequest request = BookingDto.CreateRequest.builder()
                .userId(applicant.getId()).eventId(eventId).seatsRequired(1).build();
        bookingService.create(request);

        assertThatThrownBy(() -> bookingService.create(request))
                .hasMessageContaining("already registered");
    }
}
