package com.eventbooking.service;

import com.eventbooking.dto.RegistrationDto;
import com.eventbooking.dto.RegistrationDto.Decision;
import com.eventbooking.dto.RegistrationDto.DecisionResult;
import com.eventbooking.dto.RegistrationDto.Skipped;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Shortlisting: organizers approve or decline registrations that are waiting (APPLIED).
 * Approving reserves the seat at that moment; it is skipped, not half-done, when seats run out.
 * Decisions run under the same per-event lock as bookings, so they never race a new registration
 * for the last seat. Emails go out only after the decisions are committed.
 */
@Service
@Slf4j
public class RegistrationService {

    private static final EnumSet<BookingStatus> LISTED =
            EnumSet.of(BookingStatus.APPLIED, BookingStatus.CONFIRMED, BookingStatus.DECLINED);

    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final DistributedLockService lockService;
    private final TransactionTemplate tx;
    private final EmailService emailService;
    private final SubEventService subEvents;

    public RegistrationService(EventRepository eventRepository, BookingRepository bookingRepository,
                               DistributedLockService lockService, TransactionTemplate tx, EmailService emailService,
                               SubEventService subEvents) {
        this.subEvents = subEvents;
        this.eventRepository = eventRepository;
        this.bookingRepository = bookingRepository;
        this.lockService = lockService;
        this.tx = tx;
        this.emailService = emailService;
    }

    @Transactional(readOnly = true)
    public RegistrationDto.Overview overview(Long eventId, Actor actor) {
        Event event = manageableEvent(eventId, actor);
        List<RegistrationDto.Registration> all = bookingRepository.findForEventInStatuses(eventId, LISTED)
                .stream().map(RegistrationDto.Registration::from).toList();
        int waiting = 0, approved = 0, declined = 0;
        for (var r : all) {
            switch (r.status()) {
                case APPLIED -> waiting++;
                case CONFIRMED -> approved++;
                case DECLINED -> declined++;
                default -> { }
            }
        }
        return new RegistrationDto.Overview(event.getId(), event.getName(), event.isRequiresApproval(),
                event.getAvailableSeats(), waiting, approved, declined,
                RegistrationForms.parse(event.getRegistrationQuestions()), all);
    }

    public DecisionResult decide(Long eventId, Decision decision, List<String> bookingRefs, Actor actor) {
        manageableEvent(eventId, actor);   // authorize before taking the lock
        List<String> refs = List.copyOf(new LinkedHashSet<>(bookingRefs));
        List<String> approvedRefs = new ArrayList<>();
        List<String> declinedRefs = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();

        lockService.executeWithLock(eventId, () -> tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            Event event = eventRepository.findById(eventId)
                    .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
            if (decision == Decision.APPROVE && event.getStatus() != Status.UPCOMING && event.getStatus() != Status.SOLD_OUT) {
                throw new IllegalStateException("This event is no longer open, so nobody can be approved");
            }
            for (String ref : refs) {
                Booking booking = bookingRepository.findByBookingRefWithDetails(ref).orElse(null);
                if (booking == null || !booking.getEvent().getId().equals(eventId)) {
                    skipped.add(new Skipped(ref, "Not a registration for this event"));
                    continue;
                }
                if (booking.getStatus() != BookingStatus.APPLIED) {
                    skipped.add(new Skipped(ref, "Already decided or withdrawn"));
                    continue;
                }
                if (decision == Decision.DECLINE) {
                    if (bookingRepository.decideApplication(booking.getId(), BookingStatus.DECLINED, null) == 1) {
                        declinedRefs.add(ref);
                    } else {
                        skipped.add(new Skipped(ref, "Already decided or withdrawn"));
                    }
                    continue;
                }
                // Approve: the seat is reserved now. No seats left means skipped, not an error.
                if (eventRepository.reserveSeats(eventId, booking.getSeatsBooked(), now) == 0) {
                    skipped.add(new Skipped(ref, "Not enough seats left"));
                    continue;
                }
                // The sub-events they applied for need a seat each too.
                if (!subEvents.tryReserveFor(booking.getId(), eventId, booking.getSeatsBooked())) {
                    eventRepository.releaseSeats(eventId, booking.getSeatsBooked(), now);
                    skipped.add(new Skipped(ref, "A sub-event they chose is full"));
                    continue;
                }
                if (bookingRepository.decideApplication(booking.getId(), BookingStatus.CONFIRMED, null) == 1) {
                    approvedRefs.add(ref);
                } else {
                    // Withdrawn between our read and our update: give the seats back.
                    eventRepository.releaseSeats(eventId, booking.getSeatsBooked(), now);
                    subEvents.releaseFor(booking.getId(), booking.getSeatsBooked());
                    skipped.add(new Skipped(ref, "Already decided or withdrawn"));
                }
            }
            eventRepository.markSoldOutIfEmpty(eventId, now);
            return null;
        }));

        // After commit: approved people get their ticket email, declined people a polite note.
        approvedRefs.forEach(ref -> bookingRepository.findByBookingRefWithDetails(ref)
                .ifPresent(emailService::sendBookingConfirmation));
        declinedRefs.forEach(ref -> bookingRepository.findByBookingRefWithDetails(ref)
                .ifPresent(emailService::sendApplicationDeclined));
        log.info("Event {}: {} approved, {} declined, {} skipped", eventId, approvedRefs.size(), declinedRefs.size(), skipped.size());
        int seatsLeft = eventRepository.findById(eventId).map(Event::getAvailableSeats).orElse(0);
        return new DecisionResult(approvedRefs.size(), declinedRefs.size(), skipped, seatsLeft);
    }

    private Event manageableEvent(Long eventId, Actor actor) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        if (actor == null || !(actor.admin() || actor.owns(event.getOrganizerId()))) {
            throw new AccessDeniedException("You can only manage registrations for your own events");
        }
        return event;
    }
}
