package com.eventbooking.service;

import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.CheckInDto.Outcome;
import com.eventbooking.dto.CheckInDto.Result;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Door check-in. Scan outcomes (admitted, already used, wrong event, ...) are normal results, not
 * errors, so the scanner can show each one clearly. Only "you may not run this event's door" is
 * an error.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CheckInService {

    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final TicketTokenService ticketTokenService;
    private final SubEventService subEvents;

    @Transactional
    public Result checkIn(Long eventId, CheckInDto.Request request, Actor actor) {
        return admit(manageableEvent(eventId, actor), request, actor.userId());
    }

    /**
     * The admit-once rules, shared by organizers and volunteer door links. The caller has already
     * established that it may run this event's door. checkedInBy is null for volunteer links.
     */
    @Transactional
    public Result admit(Event event, CheckInDto.Request request, Long checkedInBy) {
        Long eventId = event.getId();
        if (event.getStatus() == Status.CANCELLED) {
            return Result.of(Outcome.NOT_VALID, "This event has been cancelled");
        }

        Optional<String> ref = resolveReference(request);
        if (ref.isEmpty()) {
            return Result.of(Outcome.INVALID, "Not a valid Evently ticket");
        }
        Booking booking = bookingRepository.findByBookingRefWithDetails(ref.get()).orElse(null);
        if (booking == null) {
            return Result.of(Outcome.INVALID, "No booking found with that reference");
        }
        if (!booking.getEvent().getId().equals(eventId)) {
            // Don't reveal which other event (possibly another organizer's) it belongs to.
            return Result.of(Outcome.WRONG_EVENT, "This ticket is for a different event");
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            return Result.of(Outcome.NOT_VALID, notValidMessage(booking.getStatus()), booking);
        }

        LocalDateTime now = LocalDateTime.now();
        if (bookingRepository.markCheckedIn(booking.getId(), now, checkedInBy) == 1) {
            booking.setCheckedInAt(now);
            log.info("Checked in {} for event {} by {}", booking.getBookingRef(), eventId,
                    checkedInBy == null ? "a door volunteer" : "user " + checkedInBy);
            String admit = "Admit " + booking.getSeatsBooked() + (booking.getSeatsBooked() == 1 ? " person" : " people");
            // A typed reference proves nothing by itself (references appear in emails, exports and
            // screenshots), unlike the signed QR code. The volunteer must match the name.
            boolean typed = request.token() == null || request.token().isBlank();
            return Result.of(Outcome.ADMITTED,
                    typed ? admit + " only if they are " + booking.getUser().getName() + " (ask for ID)" : admit, booking);
        }
        // Lost the race or scanned twice: re-read (with a lock, so it is not a stale snapshot) to say why.
        Booking current = bookingRepository.findByIdLocked(booking.getId()).orElse(booking);
        if (current.getCheckedInAt() != null) {
            return Result.of(Outcome.ALREADY_CHECKED_IN, "Already checked in", current);
        }
        return Result.of(Outcome.NOT_VALID, notValidMessage(current.getStatus()), current);
    }

    @Transactional(readOnly = true)
    public CheckInDto.AttendeeList attendees(Long eventId, Actor actor) {
        return attendeesForDoor(manageableEvent(eventId, actor));
    }

    /** Attendee list and counts for an event whose door the caller may run. */
    @Transactional(readOnly = true)
    public CheckInDto.AttendeeList attendeesForDoor(Event event) {
        Long eventId = event.getId();
        List<Booking> confirmed = bookingRepository.findConfirmedForEvent(eventId);
        int seats = 0, checkedInBookings = 0, checkedInSeats = 0;
        for (Booking booking : confirmed) {
            seats += booking.getSeatsBooked();
            if (booking.getCheckedInAt() != null) {
                checkedInBookings++;
                checkedInSeats += booking.getSeatsBooked();
            }
        }
        return new CheckInDto.AttendeeList(event.getId(), event.getName(), confirmed.size(), seats,
                checkedInBookings, checkedInSeats, RegistrationForms.parse(event.getRegistrationQuestions()),
                confirmed.stream().map(CheckInDto.Attendee::from).toList());
    }

    private static final java.time.format.DateTimeFormatter CSV_TIME =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * Attendee list as CSV, for a paper backup at the door or the organizer's own records.
     * Starts with a UTF-8 byte-order mark so Excel shows non-English names correctly.
     */
    @Transactional(readOnly = true)
    public String attendeesCsv(Long eventId, Actor actor) {
        return attendeesCsv(eventId, actor, null);
    }

    /** As above; with {@code subEventId}, only the people registered for that sub-event. */
    @Transactional(readOnly = true)
    public String attendeesCsv(Long eventId, Actor actor, Long subEventId) {
        CheckInDto.AttendeeList list = attendees(eventId, actor);
        boolean fest = subEvents.hasSubEvents(eventId);
        java.util.Set<String> onlyRefs = null;
        if (subEventId != null) {
            if (subEvents.forEvent(eventId).stream().noneMatch(s -> s.getId().equals(subEventId))) {
                throw new com.eventbooking.exception.ResourceNotFoundException("Sub-event not found: " + subEventId);
            }
            java.util.Set<Long> ids = subEvents.bookingIdsWith(subEventId);
            onlyRefs = bookingRepository.findConfirmedForEvent(eventId).stream()
                    .filter(b -> ids.contains(b.getId())).map(Booking::getBookingRef)
                    .collect(java.util.stream.Collectors.toSet());
        }
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("Name,Email,Phone,Booking ref,Seats,Booked at,Checked in at");
        if (fest) {
            csv.append(",Sub-events");
        }
        for (var question : list.questions()) {
            csv.append(',').append(csvCell(question.label()));
        }
        csv.append("\r\n");
        for (CheckInDto.Attendee a : list.attendees()) {
            if (onlyRefs != null && !onlyRefs.contains(a.bookingRef())) {
                continue;
            }
            csv.append(csvCell(a.name())).append(',')
                    .append(csvCell(a.email())).append(',')
                    .append(csvCell(a.phone())).append(',')
                    .append(csvCell(a.bookingRef())).append(',')
                    .append(a.seats()).append(',')
                    .append(a.bookedAt() == null ? "" : CSV_TIME.format(a.bookedAt())).append(',')
                    .append(a.checkedInAt() == null ? "" : CSV_TIME.format(a.checkedInAt()));
            if (fest) {
                csv.append(',').append(csvCell(a.subEvents()));
            }
            for (var question : list.questions()) {
                csv.append(',').append(csvCell(RegistrationForms.display(a.answers().get(question.id()))));
            }
            csv.append("\r\n");
        }
        return csv.toString();
    }

    /**
     * Quotes a cell and neutralises spreadsheet formulas: a name like =HYPERLINK(...) typed at
     * signup must not run when the organizer opens the file. Plain phone numbers are left alone.
     */
    static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        String text = value;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 && !text.matches("^\\+?[0-9]{6,15}$")) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /** The QR token for a confirmed booking; only its owner (or an admin) may fetch it. */
    @Transactional(readOnly = true)
    public CheckInDto.Ticket ticket(String bookingRef) {
        Booking booking = bookingRepository.findByBookingRefWithDetails(bookingRef)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingRef));
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean admin = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (auth == null || (!admin && !auth.getName().equalsIgnoreCase(booking.getUser().getEmail()))) {
            throw new AccessDeniedException("You cannot view another user's ticket");
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Only confirmed bookings have a ticket");
        }
        return new CheckInDto.Ticket(booking.getBookingRef(), ticketTokenService.issue(booking.getBookingRef()));
    }

    private Optional<String> resolveReference(CheckInDto.Request request) {
        if (request == null) {
            return Optional.empty();
        }
        if (request.token() != null && !request.token().isBlank()) {
            return ticketTokenService.verify(request.token());
        }
        if (request.bookingRef() != null && !request.bookingRef().isBlank()) {
            // Typed by the organizer when an attendee's phone is dead. References are printed in
            // upper case; accept whatever case was typed.
            return Optional.of(request.bookingRef().trim().toUpperCase(Locale.ROOT));
        }
        return Optional.empty();
    }

    private Event manageableEvent(Long eventId, Actor actor) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        boolean allowed = actor != null && (actor.admin() || actor.owns(event.getOrganizerId()));
        if (!allowed) {
            throw new AccessDeniedException("You can only check people in at your own events");
        }
        return event;
    }

    private static String notValidMessage(BookingStatus status) {
        return switch (status) {
            case PENDING, PAYMENT_PENDING -> "Booking was never paid";
            case APPLIED -> "Registration hasn't been approved";
            case DECLINED -> "Registration was declined";
            case CANCELLED -> "Booking was cancelled";
            case REFUND_PENDING, REFUND_FAILED, REFUNDED -> "Booking was refunded";
            default -> "Booking is not valid for entry";
        };
    }
}
