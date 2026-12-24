package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.entity.WishlistItem;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.repository.WishlistRepository;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Self-service account deletion and the city list, against real MySQL. */
class AccountDeletionIntegrationTest extends AbstractIntegrationTest {

    @Autowired private AccountDeletionService accountDeletion;
    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private WishlistRepository wishlistRepository;

    private final List<User> users = new ArrayList<>();
    private final List<Long> events = new ArrayList<>();
    private User organizer;
    private User guest;

    @BeforeEach
    void setUp() {
        organizer = user("org", Role.ORGANIZER);
        guest = user("guest", Role.USER);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        wishlistRepository.deleteAll();
        bookingRepository.deleteAll();
        events.forEach(eventRepository::deleteById);
        users.forEach(u -> userRepository.deleteById(u.getId()));
    }

    @Test
    void deletingErasesPersonalDataAndGivesSeatsBack() {
        Long eventId = event("Workshop", "Pune", BigDecimal.ZERO, organizer);
        String ref = book(eventId, 2);
        Booking booking = bookingRepository.findByBookingRef(ref).orElseThrow();
        booking.setAnswers("{\"college\":\"IIT\"}");
        bookingRepository.save(booking);
        wishlistRepository.save(WishlistItem.builder().user(guest)
                .event(eventRepository.findById(eventId).orElseThrow()).build());
        int versionBefore = guest.getTokenVersion();

        accountDeletion.delete(guest.getEmail(), "DELETE");

        User erased = userRepository.findById(guest.getId()).orElseThrow();
        assertThat(erased.getName()).isEqualTo("Deleted user");
        assertThat(erased.getEmail()).isEqualTo("deleted-" + guest.getId() + "@deleted.invalid");
        assertThat(erased.getPhone()).isEmpty();
        assertThat(erased.getTokenVersion()).isGreaterThan(versionBefore);
        assertThat(userRepository.findByEmail(guest.getEmail())).isEmpty();
        Booking after = bookingRepository.findByBookingRef(ref).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(after.getAnswers()).isNull();
        assertThat(eventRepository.findById(eventId).orElseThrow().getAvailableSeats()).isEqualTo(20);
        assertThat(wishlistRepository.findByUserIdWithEvent(guest.getId())).isEmpty();
    }

    @Test
    void theWordDeleteMustBeTyped() {
        assertThatThrownBy(() -> accountDeletion.delete(guest.getEmail(), "yes"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(userRepository.findById(guest.getId()).orElseThrow().getEmail()).isEqualTo(guest.getEmail());
    }

    @Test
    void anOrganizerWithUpcomingEventsMustCancelThemFirst() {
        event("Meetup", "Pune", BigDecimal.ZERO, organizer);

        assertThatThrownBy(() -> accountDeletion.delete(organizer.getEmail(), "DELETE"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("organizing upcoming events");
    }

    @Test
    void aPaidUpcomingTicketBlocksDeletion() {
        Long eventId = event("Paid class", "Pune", new BigDecimal("300.00"), organizer);
        String ref = book(eventId, 1);
        Booking booking = bookingRepository.findByBookingRef(ref).orElseThrow();
        booking.setStatus(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);

        assertThatThrownBy(() -> accountDeletion.delete(guest.getEmail(), "DELETE"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("paid tickets");
        assertThat(bookingRepository.findByBookingRef(ref).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void citiesListOnlyApprovedUpcomingEventsBusiestFirst() {
        String busy = "Busytown" + System.nanoTime();
        String quiet = "Quietville" + System.nanoTime();
        event("A", busy, BigDecimal.ZERO, organizer);
        event("B", busy, BigDecimal.ZERO, organizer);
        event("C", quiet, BigDecimal.ZERO, organizer);
        Long cancelled = event("D", "Ghosttown" + System.nanoTime(), BigDecimal.ZERO, organizer);
        eventService.cancel(cancelled, Actor.admin(organizer.getId()));

        List<EventDto.City> cities = eventService.cities();

        List<String> names = cities.stream().map(EventDto.City::name).toList();
        assertThat(names).contains(busy, quiet).noneMatch(n -> n.startsWith("Ghosttown"));
        assertThat(names.indexOf(busy)).isLessThan(names.indexOf(quiet));
        assertThat(cities.get(names.indexOf(busy)).events()).isEqualTo(2);
    }

    private Long event(String name, String city, BigDecimal price, User owner) {
        Long id = eventService.create(EventDto.CreateRequest.builder()
                .name(name).venue("Hall").city(city).eventDate(LocalDateTime.now().plusDays(3))
                .totalSeats(20).ticketPrice(price).build(), Actor.admin(owner.getId())).getId();
        events.add(id);
        return id;
    }

    private String book(Long eventId, int seats) {
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                guest.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        return bookingService.create(BookingDto.CreateRequest.builder()
                .userId(guest.getId()).eventId(eventId).seatsRequired(seats).build()).getBookingRef();
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        User u = userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("3" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
        users.add(u);
        return u;
    }
}
