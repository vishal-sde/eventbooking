package com.eventbooking.service;

import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.CheckInDto.Outcome;
import com.eventbooking.entity.*;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckInServiceTest {

    private static final Actor OWNER = Actor.of(10L);

    @Mock private EventRepository eventRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private SubEventService subEvents;

    private final TicketTokenService tokens =
            new TicketTokenService("", "test-secret-test-secret-test-secret-32chars");
    private CheckInService service;
    private Event event;
    private Booking booking;

    @BeforeEach
    void setUp() {
        service = new CheckInService(eventRepository, bookingRepository, tokens, subEvents);
        event = Event.builder().id(5L).name("Fest").venue("Ground")
                .eventDate(LocalDateTime.now().plusHours(2)).totalSeats(100).availableSeats(50)
                .ticketPrice(BigDecimal.ZERO).status(Status.UPCOMING)
                .organizerId(10L).approvalStatus(ApprovalStatus.APPROVED).build();
        User attendee = User.builder().id(7L).name("Asha").email("asha@example.com").phone("9876543210")
                .password("x").role(Role.USER).build();
        booking = Booking.builder().id(70L).bookingRef("BK-1A2B3C4D").user(attendee).event(event)
                .seatsBooked(2).totalAmount(BigDecimal.ZERO).status(BookingStatus.CONFIRMED).build();
        lenient().when(eventRepository.findById(5L)).thenReturn(Optional.of(event));
        lenient().when(bookingRepository.findByBookingRefWithDetails("BK-1A2B3C4D")).thenReturn(Optional.of(booking));
    }

    private CheckInDto.Request scan() {
        return new CheckInDto.Request(tokens.issue("BK-1A2B3C4D"), null);
    }

    @Test
    void genuineConfirmedTicketIsAdmitted() {
        when(bookingRepository.markCheckedIn(eq(70L), any(), eq(10L))).thenReturn(1);

        CheckInDto.Result result = service.checkIn(5L, scan(), OWNER);

        assertThat(result.outcome()).isEqualTo(Outcome.ADMITTED);
        assertThat(result.attendeeName()).isEqualTo("Asha");
        assertThat(result.seats()).isEqualTo(2);
        assertThat(result.message()).isEqualTo("Admit 2 people");
    }

    @Test
    void secondScanReportsAlreadyCheckedIn() {
        when(bookingRepository.markCheckedIn(eq(70L), any(), eq(10L))).thenAnswer(inv -> {
            booking.setCheckedInAt(LocalDateTime.now().minusMinutes(3));
            return 0;
        });
        when(bookingRepository.findByIdLocked(70L)).thenReturn(Optional.of(booking));

        CheckInDto.Result result = service.checkIn(5L, scan(), OWNER);

        assertThat(result.outcome()).isEqualTo(Outcome.ALREADY_CHECKED_IN);
        assertThat(result.checkedInAt()).isNotNull();
    }

    @Test
    void forgedQrIsInvalidAndTouchesNothing() {
        CheckInDto.Result result = service.checkIn(5L, new CheckInDto.Request("BK-1A2B3C4D", null), OWNER);

        assertThat(result.outcome()).isEqualTo(Outcome.INVALID);
        verify(bookingRepository, never()).markCheckedIn(anyLong(), any(), any());
    }

    @Test
    void ticketForAnotherEventIsRejected() {
        Event other = Event.builder().id(6L).name("Other").build();
        booking.setEvent(other);

        assertThat(service.checkIn(5L, scan(), OWNER).outcome()).isEqualTo(Outcome.WRONG_EVENT);
        verify(bookingRepository, never()).markCheckedIn(anyLong(), any(), any());
    }

    @Test
    void cancelledOrUnpaidBookingsAreNotValid() {
        booking.setStatus(BookingStatus.CANCELLED);
        assertThat(service.checkIn(5L, scan(), OWNER).message()).isEqualTo("Booking was cancelled");

        booking.setStatus(BookingStatus.PENDING);
        assertThat(service.checkIn(5L, scan(), OWNER).outcome()).isEqualTo(Outcome.NOT_VALID);
        verify(bookingRepository, never()).markCheckedIn(anyLong(), any(), any());
    }

    @Test
    void cancelledEventAdmitsNobody() {
        event.setStatus(Status.CANCELLED);

        assertThat(service.checkIn(5L, scan(), OWNER).outcome()).isEqualTo(Outcome.NOT_VALID);
    }

    @Test
    void manualReferenceIsCaseInsensitive() {
        when(bookingRepository.markCheckedIn(eq(70L), any(), eq(10L))).thenReturn(1);

        CheckInDto.Result result = service.checkIn(5L, new CheckInDto.Request(null, " bk-1a2b3c4d "), OWNER);

        assertThat(result.outcome()).isEqualTo(Outcome.ADMITTED);
    }

    @Test
    void typedReferenceTellsTheVolunteerWhoToExpect() {
        when(bookingRepository.markCheckedIn(eq(70L), any(), eq(10L))).thenReturn(1);

        // References leak (emails, exports, screenshots); only the signed QR proves the holder.
        CheckInDto.Result result = service.checkIn(5L, new CheckInDto.Request(null, "BK-1A2B3C4D"), OWNER);

        assertThat(result.message()).isEqualTo("Admit 2 people only if they are Asha (ask for ID)");
    }

    @Test
    void unknownReferenceAndEmptyRequestAreInvalid() {
        assertThat(service.checkIn(5L, new CheckInDto.Request(null, "BK-00000000"), OWNER).outcome())
                .isEqualTo(Outcome.INVALID);
        assertThat(service.checkIn(5L, new CheckInDto.Request(null, null), OWNER).outcome())
                .isEqualTo(Outcome.INVALID);
    }

    @Test
    void otherOrganizersCannotRunThisDoor() {
        assertThatThrownBy(() -> service.checkIn(5L, scan(), Actor.of(11L)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.attendees(5L, Actor.of(11L)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminsCanRunAnyDoor() {
        when(bookingRepository.markCheckedIn(eq(70L), any(), eq(1L))).thenReturn(1);

        assertThat(service.checkIn(5L, scan(), Actor.admin(1L)).outcome()).isEqualTo(Outcome.ADMITTED);
    }

    @Test
    void csvHasHeaderRowsAndNeutralisesFormulas() {
        booking.getUser().setName("=HYPERLINK(\"http://evil\",\"x\")");
        booking.getUser().setPhone("+919876543210");
        booking.setCheckedInAt(LocalDateTime.of(2027, 1, 5, 19, 30));
        when(bookingRepository.findConfirmedForEvent(5L)).thenReturn(java.util.List.of(booking));

        String csv = service.attendeesCsv(5L, OWNER);

        assertThat(csv).startsWith("\uFEFFName,Email,Phone,Booking ref,Seats,Booked at,Checked in at\r\n");
        assertThat(csv).contains("\"'=HYPERLINK(\"\"http://evil\"\",\"\"x\"\")\"");
        assertThat(csv).contains(",\"+919876543210\",");
        assertThat(csv).contains(",2,,2027-01-05 19:30\r\n");
    }

    @Test
    void csvIsOnlyForTheEventsOrganizer() {
        assertThatThrownBy(() -> service.attendeesCsv(5L, Actor.of(11L)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void csvCellQuotingRules() {
        assertThat(CheckInService.csvCell(null)).isEmpty();
        assertThat(CheckInService.csvCell("Asha, Rao")).isEqualTo("\"Asha, Rao\"");
        assertThat(CheckInService.csvCell("-2+3")).isEqualTo("\"'-2+3\"");
        assertThat(CheckInService.csvCell("@SUM(A1)")).isEqualTo("\"'@SUM(A1)\"");
        assertThat(CheckInService.csvCell("+919876543210")).isEqualTo("\"+919876543210\"");
    }

    @Test
    void csvAddsAColumnPerQuestion() {
        event.setRegistrationQuestions(RegistrationForms.serialize(java.util.List.of(
                new com.eventbooking.dto.RegistrationQuestion("college", "College",
                        com.eventbooking.dto.RegistrationQuestion.Type.SHORT_TEXT, java.util.List.of(), true),
                new com.eventbooking.dto.RegistrationQuestion("tracks", "Tracks",
                        com.eventbooking.dto.RegistrationQuestion.Type.CHECKBOXES, java.util.List.of("Web", "AI"), false))));
        booking.setAnswers(RegistrationForms.answersJson(java.util.Map.of("college", "COEP", "tracks", java.util.List.of("Web", "AI"))));
        when(bookingRepository.findConfirmedForEvent(5L)).thenReturn(java.util.List.of(booking));

        String csv = service.attendeesCsv(5L, OWNER);

        assertThat(csv).contains("Checked in at,\"College\",\"Tracks\"\r\n");
        assertThat(csv).contains(",\"COEP\",\"Web; AI\"\r\n");
    }
}

