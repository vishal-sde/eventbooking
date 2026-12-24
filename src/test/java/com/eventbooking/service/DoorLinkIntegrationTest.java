package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.CheckInDto.Outcome;
import com.eventbooking.dto.DoorDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.DoorLinkRepository;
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

/** Volunteer door links against real MySQL. */
class DoorLinkIntegrationTest extends AbstractIntegrationTest {

    @Autowired private DoorLinkService doorLinks;
    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private TicketTokenService ticketTokens;
    @Autowired private DoorLinkRepository doorLinkRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;

    private final List<User> users = new ArrayList<>();
    private User organizer;
    private Long eventId;
    private String bookingRef;

    @BeforeEach
    void setUp() {
        organizer = user("org", Role.ORGANIZER);
        eventId = eventService.create(EventDto.CreateRequest.builder()
                .name("Meetup").venue("Cafe").eventDate(LocalDateTime.now().plusHours(2))
                .totalSeats(20).ticketPrice(BigDecimal.ZERO).build(), Actor.admin(organizer.getId())).getId();
        User guest = user("guest", Role.USER);
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                guest.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        bookingRef = bookingService.create(BookingDto.CreateRequest.builder()
                .userId(guest.getId()).eventId(eventId).seatsRequired(2).build()).getBookingRef();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void cleanUp() {
        doorLinkRepository.deleteAll();
        bookingRepository.deleteAll();
        eventRepository.deleteById(eventId);
        users.forEach(u -> userRepository.deleteById(u.getId()));
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        User u = userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("2" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
        users.add(u);
        return u;
    }

    @Test
    void aVolunteerCanScanWithoutAnAccount() {
        DoorDto.Created link = doorLinks.create(eventId, " Gate 2 - Rahul ", Actor.of(organizer.getId()));
        String ticket = ticketTokens.issue(bookingRef);

        DoorDto.Session session = doorLinks.session(link.token());
        CheckInDto.Result first = doorLinks.checkIn(link.token(), new CheckInDto.Request(ticket, null));
        CheckInDto.Result again = doorLinks.checkIn(link.token(), new CheckInDto.Request(null, bookingRef));

        assertThat(session.label()).isEqualTo("Gate 2 - Rahul");
        assertThat(session.seats()).isEqualTo(2);
        assertThat(first.outcome()).isEqualTo(Outcome.ADMITTED);
        assertThat(again.outcome()).isEqualTo(Outcome.ALREADY_CHECKED_IN);
        assertThat(bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow().getCheckedInBy()).isNull();
        assertThat(doorLinks.session(link.token()).checkedInSeats()).isEqualTo(2);
    }

    @Test
    void onlyAHashOfTheSecretIsStored() {
        DoorDto.Created link = doorLinks.create(eventId, "Gate 1", Actor.of(organizer.getId()));

        String stored = doorLinkRepository.findById(link.id()).orElseThrow().getTokenHash();

        assertThat(stored).isNotEqualTo(link.token()).hasSize(64).isEqualTo(DoorLinkService.hash(link.token()));
        assertThat(link.token()).hasSizeGreaterThanOrEqualTo(43);
    }

    @Test
    void aTurnedOffLinkStopsWorkingImmediately() {
        DoorDto.Created link = doorLinks.create(eventId, "Gate 3", Actor.of(organizer.getId()));
        doorLinks.revoke(eventId, link.id(), Actor.of(organizer.getId()));

        assertThatThrownBy(() -> doorLinks.session(link.token())).isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("turned off");
        assertThatThrownBy(() -> doorLinks.checkIn(link.token(), new CheckInDto.Request(null, bookingRef)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(doorLinks.list(eventId, Actor.of(organizer.getId()))).singleElement()
                .satisfies(l -> assertThat(l.active()).isFalse());
    }

    @Test
    void cancellingTheEventDisablesItsLinks() {
        DoorDto.Created link = doorLinks.create(eventId, "Gate 4", Actor.of(organizer.getId()));
        eventService.cancel(eventId, Actor.of(organizer.getId()));

        assertThatThrownBy(() -> doorLinks.session(link.token())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void madeUpTokensAndOtherOrganizersAreRefused() {
        assertThatThrownBy(() -> doorLinks.session("not-a-real-token")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> doorLinks.session(null)).isInstanceOf(AccessDeniedException.class);
        Actor stranger = Actor.of(user("other", Role.ORGANIZER).getId());
        assertThatThrownBy(() -> doorLinks.create(eventId, "Sneaky", stranger)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> doorLinks.list(eventId, stranger)).isInstanceOf(AccessDeniedException.class);
    }
}
