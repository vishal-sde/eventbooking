package com.eventbooking.service;

import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Category;
import com.eventbooking.entity.CertificateMode;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Status;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.BookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.eventbooking.dto.PagedResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class EventService {
    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final HostNames hostNames;
    private final PayoutProfileService payoutProfiles;
    private final EventRefundService eventRefunds;
    private final EmailService emailService;
    private final SubEventService subEvents;

    /** Max events an organizer may have waiting for review at once (spam guard). */
    static final int MAX_PENDING_PER_ORGANIZER = 10;

    @Transactional
    public EventDto.Response create(EventDto.CreateRequest request, Actor actor) {
        requireIdentified(actor);
        BigDecimal subEventMax = SubEventService.maxPrice(request.getSubEvents());
        // Paid sub-events sell tickets too, so they need verified payout details like a paid event.
        payoutProfiles.requireCanSellTickets(actor, request.getTicketPrice().max(subEventMax));
        if (!actor.admin() && actor.userId() != null
                && eventRepository.countByOrganizerIdAndApprovalStatus(actor.userId(), ApprovalStatus.PENDING)
                >= MAX_PENDING_PER_ORGANIZER) {
            throw new IllegalStateException("You have " + MAX_PENDING_PER_ORGANIZER
                    + " events waiting for review. Wait for a decision before submitting more.");
        }
        Event event = Event.builder()
                .organizerId(actor.userId())
                .approvalStatus(actor.admin() ? ApprovalStatus.APPROVED : ApprovalStatus.PENDING)
                .name(request.getName().trim())
                .venue(request.getVenue().trim())
                .city(request.getCity() != null ? request.getCity().trim() : null)
                .eventDate(request.getEventDate())
                .totalSeats(request.getTotalSeats())
                .availableSeats(request.getTotalSeats())
                .ticketPrice(request.getTicketPrice())
                .status(Status.UPCOMING)
                .category(request.getCategory() != null ? request.getCategory() : Category.OTHER)
                .imageUrl(request.getImageUrl())
                .description(request.getDescription())
                .registrationQuestions(RegistrationForms.serialize(request.getQuestions()))
                .requiresApproval(Boolean.TRUE.equals(request.getRequiresApproval()))
                .registrationDeadline(request.getRegistrationDeadline())
                .certificates(request.getCertificates() != null ? request.getCertificates() : CertificateMode.OFF)
                .certificateSignatory(blankToNull(request.getCertificateSignatory()))
                .build();
        checkRegistrationRules(event, subEventMax);
        Event saved = eventRepository.save(event);
        subEvents.save(saved, request.getSubEvents(), LocalDateTime.now());
        return withSubEvents(EventDto.Response.from(saved));
    }

    /** Adds each event's sub-events to its response (one query for the whole list). */
    private List<EventDto.Response> withSubEvents(List<EventDto.Response> responses) {
        java.util.Map<Long, List<com.eventbooking.dto.SubEventDto.Response>> byEvent =
                subEvents.responsesFor(responses.stream().map(EventDto.Response::getId).toList());
        responses.forEach(r -> r.setSubEvents(byEvent.getOrDefault(r.getId(), List.of())));
        return responses;
    }

    private EventDto.Response withSubEvents(EventDto.Response response) {
        withSubEvents(List.of(response));
        return response;
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** Public view: unapproved events are visible only to their owner and to admins. */
    @Transactional(readOnly = true)
    public EventDto.Response get(Long id, Actor viewer) {
        Event event = findEvent(id);
        if (event.getApprovalStatus() != ApprovalStatus.APPROVED && !canManage(viewer, event)) {
            throw new ResourceNotFoundException("Event not found: " + id);
        }
        EventDto.Response response = withSubEvents(EventDto.Response.from(event));
        hostNames.fill(response);
        return response;
    }

    @Transactional(readOnly = true)
    public List<EventDto.City> cities() {
        return eventRepository.upcomingCities(LocalDateTime.now()).stream()
                .map(row -> new EventDto.City(((String) row[0]).trim(), ((Number) row[1]).intValue()))
                .toList();
    }

    @Transactional(readOnly = true)
    public PagedResponse<EventDto.Response> search(
            String searchTerm,
            Status status,
            Integer minSeats,
            Category category,
            String city,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            LocalDateTime dateFrom,
            int page,
            int size,
            String sortBy,
            String sortDir) {

        // Validate sort field — never trust client input for column names
        List<String> allowedSortFields = List.of("eventDate", "name", "ticketPrice", "availableSeats");
        if (!allowedSortFields.contains(sortBy)) {
            sortBy = "eventDate"; // default
        }

        Sort sort = sortDir.equalsIgnoreCase("desc")
                ? Sort.by(sortBy).descending()
                : Sort.by(sortBy).ascending();

        Pageable pageable = PageRequest.of(page, Math.min(size, 50), sort);

        // Pass null for empty strings so the query ignores that filter
        String search = (searchTerm == null || searchTerm.isBlank()) ? null : searchTerm.trim();
        String cityFilter = (city == null || city.isBlank()) ? null : city.trim();

        Page<EventDto.Response> results = eventRepository
                .search(search, status, minSeats, category, cityFilter, minPrice, maxPrice, dateFrom, pageable)
                .map(EventDto.Response::from);
        withSubEvents(results.getContent());
        hostNames.fill(results.getContent());

        return PagedResponse.from(results);
    }

    @Transactional
    public EventDto.Response update(Long id, EventDto.UpdateRequest request, Actor actor) {
        Event event = findEvent(id);
        requireCanManage(actor, event);
        if (event.getStatus() != Status.UPCOMING) {
            throw new IllegalStateException("Only upcoming events can be updated");
        }
        String oldName = event.getName();
        String oldDescription = event.getDescription();
        String oldImage = event.getImageUrl();
        java.time.LocalDateTime oldDate = event.getEventDate();
        String oldWhere = where(event);
        String oldSubEvents = subEvents.contentSignature(id);
        BigDecimal oldSubEventMax = orZero(subEvents.maxPrice(id));
        BigDecimal newSubEventMax = request.getSubEvents() != null
                ? SubEventService.maxPrice(request.getSubEvents()) : oldSubEventMax;
        event.setName(request.getName().trim());
        event.setVenue(request.getVenue().trim());
        event.setCity(request.getCity() != null ? request.getCity().trim() : null);
        event.setEventDate(request.getEventDate());
        // Turning a free event paid (entry fee or a sub-event) needs verified payout details.
        if (orZero(event.getTicketPrice()).max(oldSubEventMax).signum() <= 0) {
            payoutProfiles.requireCanSellTickets(actor, request.getTicketPrice().max(newSubEventMax));
        }
        event.setTicketPrice(request.getTicketPrice());
        if (request.getCategory() != null) {
            event.setCategory(request.getCategory());
        }
        event.setImageUrl(request.getImageUrl());
        event.setDescription(request.getDescription());
        if (request.getQuestions() != null) {
            event.setRegistrationQuestions(RegistrationForms.serialize(request.getQuestions()));
        }
        if (request.getRequiresApproval() != null) {
            event.setRequiresApproval(request.getRequiresApproval());
        }
        event.setRegistrationDeadline(request.getRegistrationDeadline());
        // Certificate settings are not shown before the event, so changing them needs no new review.
        if (request.getCertificates() != null) {
            event.setCertificates(request.getCertificates());
        }
        if (request.getCertificateSignatory() != null) {
            event.setCertificateSignatory(blankToNull(request.getCertificateSignatory()));
        }
        checkRegistrationRules(event, newSubEventMax);
        subEvents.save(event, request.getSubEvents(), LocalDateTime.now());
        // An organizer fixing a rejected event is resubmitting it for review.
        if (!actor.admin() && event.getApprovalStatus() == ApprovalStatus.REJECTED) {
            event.setApprovalStatus(ApprovalStatus.PENDING);
            event.setRejectionReason(null);
        }
        boolean dateChanged = !oldDate.equals(event.getEventDate());
        boolean venueChanged = !java.util.Objects.equals(oldWhere, where(event));
        // What visitors see was approved by a person; changing it needs approving again, otherwise an
        // approved "workshop" could be turned into anything. Bookings already made stay valid.
        boolean contentChanged = dateChanged || venueChanged
                || !java.util.Objects.equals(oldName, event.getName())
                || !java.util.Objects.equals(oldDescription, event.getDescription())
                || !java.util.Objects.equals(oldImage, event.getImageUrl())
                || !java.util.Objects.equals(oldSubEvents, subEvents.contentSignature(id));
        if (!actor.admin() && event.getApprovalStatus() == ApprovalStatus.APPROVED && contentChanged) {
            event.setApprovalStatus(ApprovalStatus.PENDING);
            log.info("Event {} edited by its organizer: back to review", id);
        }
        Event saved = eventRepository.save(event);
        if (dateChanged || venueChanged) {
            String name = saved.getName();
            java.time.LocalDateTime newDate = saved.getEventDate();
            String newWhere = where(saved);
            // Plain values only: the emails are sent after commit, outside this transaction.
            List<String[]> people = bookingRepository.findConfirmedForEvent(id).stream()
                    .map(b -> new String[]{b.getUser().getEmail(), b.getUser().getName(), b.getBookingRef()})
                    .toList();
            afterCommit(() -> people.forEach(p ->
                    emailService.sendEventChanged(p[0], p[1], name, p[2], oldDate, newDate, oldWhere, newWhere)));
        }
        return withSubEvents(EventDto.Response.from(saved));
    }

    @Transactional
    public EventDto.Response cancel(Long id, Actor actor) {
        Event event = eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + id));
        requireCanManage(actor, event);
        if (event.getStatus() == Status.COMPLETED) {
            throw new IllegalStateException("A completed event cannot be cancelled");
        }
        event.setStatus(Status.CANCELLED);
        Event saved = eventRepository.save(event);
        bookingRepository.cancelActiveForEvent(id,java.time.LocalDateTime.now());
        afterCommit(() -> eventRefunds.refundCancelledEvent(id));
        return EventDto.Response.from(saved);
    }

    /** The organizer's own events, in every approval state. */
    @Transactional(readOnly = true)
    public PagedResponse<EventDto.Response> listMine(Actor actor, int page, int size) {
        requireIdentified(actor);   // a null id would make the query match every event
        Page<EventDto.Response> results = eventRepository
                .findManaged(actor.userId(), null, managedPage(page, size))
                .map(EventDto.Response::from);
        withSubEvents(results.getContent());
        return PagedResponse.from(results);
    }

    /** Moderation queue (admin). A null approval filter lists everything. */
    @Transactional(readOnly = true)
    public PagedResponse<EventDto.Response> listForReview(ApprovalStatus approval, int page, int size) {
        Page<EventDto.Response> results = eventRepository
                .findManaged(null, approval, managedPage(page, size))
                .map(EventDto.Response::from);
        withSubEvents(results.getContent());
        return PagedResponse.from(results);
    }

    @Transactional
    public EventDto.Response approve(Long id) {
        Event event = eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + id));
        if (event.getStatus() == Status.CANCELLED || event.getStatus() == Status.COMPLETED) {
            throw new IllegalStateException("A cancelled or completed event cannot be approved");
        }
        event.setApprovalStatus(ApprovalStatus.APPROVED);
        event.setRejectionReason(null);
        return EventDto.Response.from(eventRepository.save(event));
    }

    /**
     * Rejecting hides the event and blocks new bookings. It does not touch bookings that already
     * exist; an admin who wants those refunded must cancel the event instead.
     */
    @Transactional
    public EventDto.Response reject(Long id, String reason) {
        Event event = eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + id));
        event.setApprovalStatus(ApprovalStatus.REJECTED);
        event.setRejectionReason(reason.trim());
        return EventDto.Response.from(eventRepository.save(event));
    }

    @Transactional(readOnly = true)
    public Category[] categories() {
        return Category.values();
    }

    private Event findEvent(Long id) {
        return eventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + id));
    }

    private static Pageable managedPage(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50),
                Sort.by("createdAt").descending());
    }

    private static void checkRegistrationRules(Event event, BigDecimal subEventMax) {
        if (event.isRequiresApproval()
                && (orZero(event.getTicketPrice()).signum() > 0 || orZero(subEventMax).signum() > 0)) {
            throw new IllegalArgumentException("Approving registrations is available for free events for now");
        }
        if (event.getRegistrationDeadline() != null && event.getEventDate() != null
                && event.getRegistrationDeadline().isAfter(event.getEventDate())) {
            throw new IllegalArgumentException("Registrations must close before the event starts");
        }
    }

    private static void requireIdentified(Actor actor) {
        if (actor == null || actor.userId() == null) {
            throw new AccessDeniedException("Could not identify the signed-in user");
        }
    }

    private static String where(Event event) {
        return event.getVenue() + (event.getCity() != null && !event.getCity().isBlank() ? ", " + event.getCity() : "");
    }

    private static boolean canManage(Actor actor, Event event) {
        return actor != null && (actor.admin() || actor.owns(event.getOrganizerId()));
    }

    private static void requireCanManage(Actor actor, Event event) {
        if (!canManage(actor, event)) {
            throw new AccessDeniedException("You can only manage your own events");
        }
    }

    /**
     * Runs once the current transaction has committed (refunds call the payment provider, which
     * must never happen inside a database transaction, and only for a cancellation that stuck).
     */
    private static void afterCommit(Runnable action) {
        Runnable safe = () -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.error("After-commit step failed: {}", e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { safe.run(); }
                    });
        } else {
            safe.run();
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
