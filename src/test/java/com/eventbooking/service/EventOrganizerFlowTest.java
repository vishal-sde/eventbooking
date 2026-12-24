package com.eventbooking.service;

import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** Ownership and approval rules for organizer-published events. */
@ExtendWith(MockitoExtension.class)
@DisplayName("Organizer event flow")
class EventOrganizerFlowTest {

    private static final Actor OWNER = Actor.of(10L);
    private static final Actor OTHER_ORGANIZER = Actor.of(11L);
    private static final Actor ADMIN = Actor.admin(1L);

    @Mock private EventRepository eventRepository;
    @Mock private HostNames hostNames;
    @Mock private PayoutProfileService payoutProfiles;
    @Mock private EventRefundService eventRefunds;
    @Mock private EmailService emailService;
    @Mock private BookingRepository bookingRepository;
    @Mock private SubEventService subEvents;
    @InjectMocks private EventService eventService;

    private Event pendingEvent;

    @BeforeEach
    void setUp() {
        pendingEvent = Event.builder()
                .id(5L).name("Fest").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(20))
                .totalSeats(100).availableSeats(100)
                .ticketPrice(new BigDecimal("100.00"))
                .status(Status.UPCOMING)
                .organizerId(10L)
                .approvalStatus(ApprovalStatus.PENDING)
                .build();
    }

    private EventDto.CreateRequest createRequest() {
        return EventDto.CreateRequest.builder()
                .name("Fest").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(20))
                .totalSeats(100).ticketPrice(new BigDecimal("100.00"))
                .build();
    }

    private EventDto.UpdateRequest updateRequest() {
        return EventDto.UpdateRequest.builder()
                .name("Fest v2").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(21))
                .ticketPrice(new BigDecimal("120.00"))
                .build();
    }

    // ── create ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("organizer's new event is PENDING and owned by them")
    void organizerCreatesPending() {
        when(eventRepository.countByOrganizerIdAndApprovalStatus(10L, ApprovalStatus.PENDING)).thenReturn(0L);
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));

        EventDto.Response response = eventService.create(createRequest(), OWNER);

        assertThat(response.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(response.getOrganizerId()).isEqualTo(10L);
    }

    @Test
    @DisplayName("admin's new event is APPROVED immediately")
    void adminCreatesApproved() {
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));

        EventDto.Response response = eventService.create(createRequest(), ADMIN);

        assertThat(response.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(eventRepository, never()).countByOrganizerIdAndApprovalStatus(anyLong(), any());
    }

    @Test
    @DisplayName("organizer with too many pending events cannot submit another")
    void pendingCapEnforced() {
        when(eventRepository.countByOrganizerIdAndApprovalStatus(10L, ApprovalStatus.PENDING))
                .thenReturn((long) EventService.MAX_PENDING_PER_ORGANIZER);

        assertThatThrownBy(() -> eventService.create(createRequest(), OWNER))
                .isInstanceOf(IllegalStateException.class);
        verify(eventRepository, never()).save(any());
    }

    // ── visibility ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("pending event is hidden from anonymous users and other organizers")
    void pendingHiddenFromStrangers() {
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));

        assertThatThrownBy(() -> eventService.get(5L, null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> eventService.get(5L, OTHER_ORGANIZER)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("pending event is visible to its owner and to admins")
    void pendingVisibleToOwnerAndAdmin() {
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));

        assertThat(eventService.get(5L, OWNER).getId()).isEqualTo(5L);
        assertThat(eventService.get(5L, ADMIN).getId()).isEqualTo(5L);
    }

    // ── ownership ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("another organizer cannot update or cancel the event")
    void strangerCannotModify() {
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(pendingEvent));

        assertThatThrownBy(() -> eventService.update(5L, updateRequest(), OTHER_ORGANIZER))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> eventService.cancel(5L, OTHER_ORGANIZER))
                .isInstanceOf(AccessDeniedException.class);
        verify(eventRepository, never()).save(any());
        verifyNoInteractions(bookingRepository);
    }

    @Test
    @DisplayName("organizer fixing a rejected event resubmits it for review")
    void editingRejectedResubmits() {
        pendingEvent.setApprovalStatus(ApprovalStatus.REJECTED);
        pendingEvent.setRejectionReason("Poster is blurry");
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));

        EventDto.Response response = eventService.update(5L, updateRequest(), OWNER);

        assertThat(response.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(response.getRejectionReason()).isNull();
    }

    @Test
    @DisplayName("changing only the price of an approved event keeps it live")
    void priceOnlyEditStaysApproved() {
        pendingEvent.setApprovalStatus(ApprovalStatus.APPROVED);
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));
        EventDto.UpdateRequest sameContent = EventDto.UpdateRequest.builder()
                .name("Fest").venue("Main Ground").eventDate(pendingEvent.getEventDate())
                .ticketPrice(new BigDecimal("120.00")).build();

        assertThat(eventService.update(5L, sameContent, OWNER).getApprovalStatus())
                .isEqualTo(ApprovalStatus.APPROVED);
        verify(emailService, never()).sendEventChanged(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("renaming or moving an approved event sends it back to review and tells ticket holders")
    void contentEditGoesBackToReview() {
        pendingEvent.setApprovalStatus(ApprovalStatus.APPROVED);
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));
        com.eventbooking.entity.User holder = com.eventbooking.entity.User.builder()
                .id(30L).name("Asha").email("asha@test.com").build();
        when(bookingRepository.findConfirmedForEvent(5L)).thenReturn(List.of(
                com.eventbooking.entity.Booking.builder().bookingRef("BK-1").user(holder).event(pendingEvent).build()));

        EventDto.Response response = eventService.update(5L, updateRequest(), OWNER);   // new name and date

        assertThat(response.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        verify(emailService).sendEventChanged(eq("asha@test.com"), eq("Asha"), eq("Fest v2"), eq("BK-1"),
                any(), any(), eq("Main Ground"), eq("Main Ground"));
    }

    @Test
    @DisplayName("an admin editing an approved event doesn't send it back to review")
    void adminEditStaysApproved() {
        pendingEvent.setApprovalStatus(ApprovalStatus.APPROVED);
        when(eventRepository.findById(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));

        assertThat(eventService.update(5L, updateRequest(), Actor.admin(1L)).getApprovalStatus())
                .isEqualTo(ApprovalStatus.APPROVED);
    }

    // ── moderation ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("approve makes a pending event public")
    void approve() {
        when(eventRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(pendingEvent));
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));

        assertThat(eventService.approve(5L).getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("a cancelled event cannot be approved")
    void approveCancelledFails() {
        pendingEvent.setStatus(Status.CANCELLED);
        when(eventRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(pendingEvent));

        assertThatThrownBy(() -> eventService.approve(5L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("reject stores a trimmed reason and does not cancel bookings")
    void reject() {
        when(eventRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(pendingEvent));
        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        when(eventRepository.save(saved.capture())).thenAnswer(i -> i.getArgument(0));

        EventDto.Response response = eventService.reject(5L, "  Missing venue details  ");

        assertThat(response.getApprovalStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(saved.getValue().getRejectionReason()).isEqualTo("Missing venue details");
        verifyNoInteractions(bookingRepository);
    }

    // ── registration rules ────────────────────────────────────────────────────

    @Test
    @DisplayName("approval mode is refused for paid events (for now)")
    void approvalNeedsAFreeEvent() {
        when(eventRepository.countByOrganizerIdAndApprovalStatus(10L, ApprovalStatus.PENDING)).thenReturn(0L);
        EventDto.CreateRequest request = createRequest();
        request.setRequiresApproval(true);

        assertThatThrownBy(() -> eventService.create(request, OWNER))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("free events");
        verify(eventRepository, never()).save(any());
    }

    @Test
    @DisplayName("registrations must close before the event starts")
    void deadlineBeforeEvent() {
        when(eventRepository.countByOrganizerIdAndApprovalStatus(10L, ApprovalStatus.PENDING)).thenReturn(0L);
        EventDto.CreateRequest request = createRequest();
        request.setRegistrationDeadline(request.getEventDate().plusHours(1));

        assertThatThrownBy(() -> eventService.create(request, OWNER))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("before the event");
    }

    @Test
    @DisplayName("a free event can use approval mode and a deadline")
    void freeEventWithApprovalAndDeadline() {
        when(eventRepository.countByOrganizerIdAndApprovalStatus(10L, ApprovalStatus.PENDING)).thenReturn(0L);
        when(eventRepository.save(any(Event.class))).thenAnswer(i -> i.getArgument(0));
        EventDto.CreateRequest request = createRequest();
        request.setTicketPrice(BigDecimal.ZERO);
        request.setRequiresApproval(true);
        request.setRegistrationDeadline(request.getEventDate().minusDays(1));

        EventDto.Response response = eventService.create(request, OWNER);

        assertThat(response.isRequiresApproval()).isTrue();
        assertThat(response.isRegistrationOpen()).isTrue();
    }
}

