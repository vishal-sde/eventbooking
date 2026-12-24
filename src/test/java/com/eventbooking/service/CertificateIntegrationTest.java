package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.CertificateDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.CertificateMode;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.exception.DuplicateResourceException;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.AwardRepository;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Certificates on real MySQL: who gets one (checked-in only / everyone), IDs issued once, awards,
 * the PDF itself, the organizer's ZIP, the public check, permissions, and withdrawal.
 *
 * A free event (so registrations confirm at once) with certificates for checked-in people only.
 * Tests move the event into the past and mark check-ins directly in the database.
 */
class CertificateIntegrationTest extends AbstractIntegrationTest {

    private static final String BASE = "https://evently.test";

    @Autowired private CertificateService certificateService;
    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private EventRepository eventRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private AwardRepository awardRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TransactionTemplate tx;
    @Autowired private JdbcClient jdbc;

    private User organizer;
    private final List<User> people = new ArrayList<>();
    private Long eventId;

    @BeforeEach
    void setUp() {
        organizer = user("host", Role.ORGANIZER);
        EventDto.Response event = eventService.create(EventDto.CreateRequest.builder()
                .name("Technova 2027").venue("Main Block").city("Coimbatore")
                .eventDate(LocalDateTime.now().plusDays(10)).totalSeats(50)
                .ticketPrice(BigDecimal.ZERO)
                .certificates(CertificateMode.CHECKED_IN)
                .certificateSignatory("  Dr. R. Kumar, Convener  ")
                .build(), Actor.admin(organizer.getId()));   // admin-created: approved, owned by organizer
        eventId = event.getId();
        assertThat(event.getCertificates()).isEqualTo(CertificateMode.CHECKED_IN);
        assertThat(event.getCertificateSignatory()).isEqualTo("Dr. R. Kumar, Convener");
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        bookingRepository.deleteAll();   // awards go with their bookings
        eventRepository.deleteById(eventId);
        people.forEach(u -> userRepository.deleteById(u.getId()));   // includes the organizers
    }

    @Test
    @DisplayName("nothing before the event starts, even for someone checked in")
    void nothingBeforeTheEvent() {
        User asha = user("asha", Role.USER);
        BookingDto.Response booking = book(asha);
        checkIn(booking.getBookingRef());

        assertThat(certificateService.forBooking(booking.getBookingRef(), Actor.of(asha.getId()))).isEmpty();
        assertThatThrownBy(() -> certificateService.addAward(eventId,
                new CertificateDto.AwardRequest(booking.getBookingRef(), "First place"), Actor.of(organizer.getId())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("once the event has started");
    }

    @Test
    @DisplayName("checked-in only: the checked-in attendee gets one ID, kept across requests; the other gets none")
    void checkedInOnly() {
        User asha = user("asha", Role.USER), ravi = user("ravi", Role.USER);
        String ashaRef = book(asha).getBookingRef();
        String raviRef = book(ravi).getBookingRef();
        checkIn(ashaRef);
        startEvent();

        List<CertificateDto.Item> first = certificateService.forBooking(ashaRef, Actor.of(asha.getId()));
        assertThat(first).hasSize(1);
        assertThat(first.get(0).kind()).isEqualTo("participation");
        assertThat(first.get(0).code()).matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{10}");
        assertThat(first.get(0).fileName()).startsWith("certificate-asha").endsWith(".pdf");
        assertThat(certificateService.forBooking(ashaRef, Actor.of(asha.getId())).get(0).code())
                .isEqualTo(first.get(0).code());

        assertThat(certificateService.forBooking(raviRef, Actor.of(ravi.getId()))).isEmpty();
        assertThat(ticket(ashaRef).isCertificateAvailable()).isTrue();    // the ticket shows the button
        assertThat(ticket(raviRef).isCertificateAvailable()).isFalse();
    }

    @Test
    @DisplayName("the PDF is a real PDF with the person's name in it")
    void pdfDownload() {
        User asha = user("asha", Role.USER);
        String ref = book(asha).getBookingRef();
        checkIn(ref);
        startEvent();
        String code = certificateService.forBooking(ref, Actor.of(asha.getId())).get(0).code();

        CertificateService.Pdf pdf = certificateService.pdf(ref, code.toLowerCase(), Actor.of(asha.getId()), BASE);
        assertThat(new String(pdf.bytes(), 0, 8, StandardCharsets.ISO_8859_1)).startsWith("%PDF-1.7");
        assertThat(new String(pdf.bytes(), StandardCharsets.ISO_8859_1)).contains("%%EOF");
        assertThat(pdf.bytes().length).isBetween(20_000, 400_000);

        assertThatThrownBy(() -> certificateService.pdf(ref, "23456789AB", Actor.of(asha.getId()), BASE))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("everyone mode: all confirmed registrations get one, checked in or not")
    void everyoneMode() {
        User ravi = user("ravi", Role.USER);
        String ref = book(ravi).getBookingRef();
        startEvent();
        // Changed after the event, as organizers usually do, through the certificates screen.
        CertificateDto.Overview changed = certificateService.updateSettings(eventId,
                new CertificateDto.Settings(CertificateMode.EVERYONE, "  "), Actor.of(organizer.getId()));
        assertThat(changed.mode()).isEqualTo(CertificateMode.EVERYONE);
        assertThat(changed.signatory()).isNull();

        assertThat(certificateService.forBooking(ref, Actor.of(ravi.getId()))).hasSize(1);
        CertificateDto.Overview overview = certificateService.overview(eventId, Actor.of(organizer.getId()));
        assertThat(overview.eligible()).isEqualTo(1);
        assertThat(overview.confirmed()).isEqualTo(1);
        assertThat(overview.checkedIn()).isZero();
        assertThat(overview.eventStarted()).isTrue();
    }

    @Test
    @DisplayName("awards: own certificate and ID, no duplicates, checked-in rule, removable")
    void awards() {
        User asha = user("asha", Role.USER), ravi = user("ravi", Role.USER);
        String ashaRef = book(asha).getBookingRef();
        String raviRef = book(ravi).getBookingRef();
        checkIn(ashaRef);
        startEvent();
        Actor host = Actor.of(organizer.getId());

        CertificateDto.Award award = certificateService.addAward(eventId,
                new CertificateDto.AwardRequest(ashaRef.toLowerCase(), "  First place  –   Paper presentation "), host);
        assertThat(award.title()).isEqualTo("First place – Paper presentation");
        assertThat(award.attendeeName()).isEqualTo("asha");

        List<CertificateDto.Item> items = certificateService.forBooking(ashaRef, Actor.of(asha.getId()));
        assertThat(items).extracting(CertificateDto.Item::kind).containsExactly("participation", "award");
        assertThat(items.get(1).code()).isEqualTo(award.code()).isNotEqualTo(items.get(0).code());
        assertThat(certificateService.pdf(ashaRef, award.code(), Actor.of(asha.getId()), BASE).fileName())
                .isEqualTo("certificate-asha-first-place-paper-presentation.pdf");

        assertThatThrownBy(() -> certificateService.addAward(eventId,
                new CertificateDto.AwardRequest(ashaRef, "First place – Paper presentation"), host))
                .isInstanceOf(DuplicateResourceException.class);
        assertThatThrownBy(() -> certificateService.addAward(eventId,
                new CertificateDto.AwardRequest(raviRef, "Second place"), host))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("wasn't checked in");

        assertThat(certificateService.overview(eventId, host).awards()).hasSize(1);
        certificateService.removeAward(eventId, award.id(), host);
        assertThat(certificateService.verify(award.code())).isEmpty();
        assertThat(certificateService.overview(eventId, host).awards()).isEmpty();
    }

    @Test
    @DisplayName("only the attendee, the organizer or an admin can see certificates; only the organizer manages awards")
    void permissions() {
        User asha = user("asha", Role.USER), stranger = user("stranger", Role.USER);
        User otherHost = user("otherhost", Role.ORGANIZER);
        String ref = book(asha).getBookingRef();
        checkIn(ref);
        startEvent();

        assertThatThrownBy(() -> certificateService.forBooking(ref, Actor.of(stranger.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> certificateService.forBooking(ref, null))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(certificateService.forBooking(ref, Actor.of(organizer.getId()))).hasSize(1);
        assertThat(certificateService.forBooking(ref, Actor.admin(stranger.getId()))).hasSize(1);

        assertThatThrownBy(() -> certificateService.addAward(eventId,
                new CertificateDto.AwardRequest(ref, "Winner"), Actor.of(otherHost.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> certificateService.allForEvent(eventId, Actor.of(asha.getId()), BASE))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("the organizer's ZIP has every participation and award certificate, with unique names")
    void allForEvent() {
        User a1 = user("asha", Role.USER), a2 = user("asha", Role.USER);   // same name on purpose
        String r1 = book(a1).getBookingRef(), r2 = book(a2).getBookingRef();
        checkIn(r1);
        checkIn(r2);
        startEvent();
        certificateService.addAward(eventId, new CertificateDto.AwardRequest(r1, "Winner"), Actor.of(organizer.getId()));

        List<CertificateService.Named> all = certificateService.allForEvent(eventId, Actor.of(organizer.getId()), BASE);
        assertThat(all).hasSize(3);
        assertThat(all).extracting(CertificateService.Named::fileName)
                .containsExactly("certificate-asha.pdf", "certificate-asha-2.pdf", "certificate-asha-winner.pdf");
        assertThat(all.get(0).data().verifyUrl()).startsWith(BASE + "/c/");
        assertThat(all.get(0).data().signatory()).isEqualTo("Dr. R. Kumar, Convener");
        assertThat(certificateService.render(all.get(2).data())).isNotEmpty();
    }

    @Test
    @DisplayName("public check: finds valid IDs in any format, and stops when certificates are withdrawn")
    void verifyAndWithdraw() {
        User asha = user("asha", Role.USER);
        String ref = book(asha).getBookingRef();
        checkIn(ref);
        startEvent();
        String code = certificateService.forBooking(ref, Actor.of(asha.getId())).get(0).code();
        String typed = (code.substring(0, 5) + "-" + code.substring(5)).toLowerCase();

        CertificateDto.Verification found = certificateService.verify(typed).orElseThrow();
        assertThat(found.recipientName()).isEqualTo("asha");
        assertThat(found.eventName()).isEqualTo("Technova 2027");
        assertThat(found.kind()).isEqualTo("participation");
        assertThat(found.eventPublic()).isTrue();

        assertThat(certificateService.verify("not-a-code")).isEmpty();
        assertThat(certificateService.verify("23456789AB")).isEmpty();

        setMode(CertificateMode.OFF);
        assertThat(certificateService.verify(code)).isEmpty();
        assertThat(certificateService.forBooking(ref, Actor.of(asha.getId()))).isEmpty();
    }

    @Test
    @DisplayName("a deleted account's certificates and awards stop verifying")
    void deletedAccount() {
        User asha = user("asha", Role.USER);
        String ref = book(asha).getBookingRef();
        checkIn(ref);
        startEvent();
        String code = certificateService.forBooking(ref, Actor.of(asha.getId())).get(0).code();
        String awardCode = certificateService.addAward(eventId, new CertificateDto.AwardRequest(ref, "Winner"),
                Actor.of(organizer.getId())).code();

        tx.executeWithoutResult(s -> {   // the clean-up steps AccountDeletionService runs
            bookingRepository.deleteAwardsForUser(asha.getId());
            bookingRepository.clearCertificateCodesForUser(asha.getId());
        });

        assertThat(certificateService.verify(code)).isEmpty();
        assertThat(certificateService.verify(awardCode)).isEmpty();
        assertThat(awardRepository.countByEventId(eventId)).isZero();
    }

    // ---- helpers ----

    private BookingDto.Response book(User who) {
        signIn(who);
        try {
            BookingDto.Response booking = bookingService.create(BookingDto.CreateRequest.builder()
                    .userId(who.getId()).eventId(eventId).seatsRequired(1).build());
            assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);   // free: confirmed at once
            return booking;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** The booking as the tickets screen gets it. */
    private BookingDto.Response ticket(String ref) {
        return BookingDto.Response.from(bookingRepository.findByBookingRefWithDetails(ref).orElseThrow());
    }

    private void checkIn(String ref) {
        jdbc.sql("UPDATE bookings SET checked_in_at = ? WHERE booking_ref = ?")
                .params(LocalDateTime.now(), ref).update();
    }

    private void startEvent() {
        jdbc.sql("UPDATE events SET event_date = ? WHERE id = ?")
                .params(LocalDateTime.now().minusHours(2), eventId).update();
    }

    private void setMode(CertificateMode mode) {
        jdbc.sql("UPDATE events SET certificates = ? WHERE id = ?").params(mode.name(), eventId).update();
    }

    private void signIn(User who) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                who.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        User saved = userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("6" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
        people.add(saved);
        return saved;
    }
}
