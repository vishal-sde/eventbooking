package com.eventbooking.service;

import com.eventbooking.dto.BookingDto;
import com.eventbooking.entity.*;
import com.eventbooking.exception.DuplicateBookingException;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.exception.SeatsUnavailableException;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final EventRepository eventRepository;
    private final DistributedLockService lockService;
    private final EmailService emailService;
    private final TransactionTemplate tx;
    private final IdempotencyService idempotencyService;
    private final SubEventService subEvents;


    public BookingDto.Response create(BookingDto.CreateRequest request) {
        User user = userRepository.findById(request.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "User not found: " + request.getUserId()));
        requireOwnerOrAdmin(user);


        BookingDto.Response created = lockService.executeWithLock(request.getEventId(),
                () -> tx.execute(status ->  processCreate(request, user)));
        // Free RSVPs are confirmed on the spot. Email only after the transaction has committed,
        // so a rolled-back booking never produces a confirmation.
        if (created != null && created.getStatus() == BookingStatus.CONFIRMED) {
            bookingRepository.findByBookingRefWithDetails(created.getBookingRef())
                    .ifPresent(emailService::sendBookingConfirmation);
        } else if (created != null && created.getStatus() == BookingStatus.APPLIED) {
            bookingRepository.findByBookingRefWithDetails(created.getBookingRef())
                    .ifPresent(emailService::sendApplicationReceived);
        }
        return created;
    }

    /** How long a paid booking holds its seats before payment must start. */
    static final int PAYMENT_HOLD_MINUTES = 5;

    private static final java.util.regex.Pattern IDEMPOTENCY_KEY =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_-]{8,100}$");

    public IdempotencyService.Result<BookingDto.Response> createIdempotent(
            BookingDto.CreateRequest request, String idempotencyKey) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new IllegalStateException(
                    "Idempotency-Key header is required (8-100 characters: letters, digits, - or _)");
        }
        User user = userRepository.findById(request.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + request.getUserId()));
        requireOwnerOrAdmin(user);   // authorize BEFORE touching idempotency state

        return idempotencyService.execute(user.getId(), "POST /api/bookings", idempotencyKey,
                request, BookingDto.Response.class, () -> create(request));
    }


    @Transactional
    protected BookingDto.Response processCreate(BookingDto.CreateRequest request, User user) {
        LocalDateTime now = LocalDateTime.now();
        Event event = eventRepository.findById(request.getEventId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Event not found: " + request.getEventId()));

        if (event.getApprovalStatus() != com.eventbooking.entity.ApprovalStatus.APPROVED) {
            throw new IllegalStateException("This event is not open for booking");
        }
        if(event.getStatus()==Status.SOLD_OUT){
            throw new SeatsUnavailableException("Event is sold out");
        }
        if (event.getStatus() != Status.UPCOMING ||
                !event.getEventDate().isAfter(now)) {
            throw new IllegalStateException("This event is not open for booking");
        }
        if (event.getRegistrationDeadline() != null && !now.isBefore(event.getRegistrationDeadline())) {
            throw new IllegalStateException("Registration for this event has closed");
        }
        if(bookingRepository.existsByUserIdAndEventIdAndStatusIn(
                user.getId(),event.getId(),BookingStatus.ACTIVE)){
            throw new DuplicateBookingException("You're already registered for this event");
        }
        if (bookingRepository.findByUserIdAndEventIdAndStatus(
                user.getId(), event.getId(), BookingStatus.CONFIRMED).isPresent()) {
            throw new DuplicateBookingException(
                    "You already have a confirmed booking for this event");
        }
        // Check the registration form before any seat is reserved.
        String answers = RegistrationForms.answersJson(RegistrationForms.validateAnswers(
                RegistrationForms.parse(event.getRegistrationQuestions()), request.getAnswers()));
        // A fest with sub-events: which ones, and what they add to the price.
        SubEventService.Selection chosen = subEvents.choose(event, request.getSubEventIds());
        if (event.isRequiresApproval()) {
            // Shortlisting: the application holds no seat. A seat is reserved only on approval.
            Booking application = bookingRepository.save(Booking.builder()
                    .user(user)
                    .event(event)
                    .seatsBooked(request.getSeatsRequired())
                    .totalAmount(BigDecimal.ZERO)
                    .status(BookingStatus.APPLIED)
                    .answers(answers)
                    .sessionNames(chosen.names())
                    .build());
            subEvents.link(application.getId(), chosen.ids());   // seats are taken on approval
            log.info("Application {} for event {}", application.getBookingRef(), event.getId());
            return BookingDto.Response.from(application);
        }
        if(eventRepository.reserveSeats(event.getId(),request.getSeatsRequired(),now)==0){
            throw new SeatsUnavailableException("Not enough seats available");
        }
        if (event.getAvailableSeats() < request.getSeatsRequired()) {
            throw new SeatsUnavailableException(
                    "Only " + event.getAvailableSeats() + " seats are available");
        }

        event.setAvailableSeats(event.getAvailableSeats() - request.getSeatsRequired());
        if (event.getAvailableSeats() == 0) {
            event.setStatus(Status.SOLD_OUT);
        }
        // All or nothing: if one chosen sub-event is full, this throws and the whole booking
        // (including the fest seat above) rolls back.
        subEvents.reserve(event.getId(), chosen.sessions(), request.getSeatsRequired());

        // Entry fee for the fest (often 0) plus the chosen sub-events, per seat.
        BigDecimal total = event.getTicketPrice().add(chosen.pricePerSeat())
                .multiply(BigDecimal.valueOf(request.getSeatsRequired()));
        // A free event is an RSVP: nothing to pay, so no hold and no expiry. Paid events keep the
        // short PENDING hold that the expiry job releases if payment never arrives.
        boolean free = total.signum() == 0;
        Booking booking = Booking.builder()
                .user(user)
                .event(event)
                .seatsBooked(request.getSeatsRequired())
                .totalAmount(total)
                .status(free ? BookingStatus.CONFIRMED : BookingStatus.PENDING)
                .answers(answers)
                .sessionNames(chosen.names())
                .expiresAt(free ? null : LocalDateTime.now().plusMinutes(PAYMENT_HOLD_MINUTES))
                .build();

        Booking saved = bookingRepository.save(booking);
        subEvents.link(saved.getId(), chosen.ids());
        eventRepository.markSoldOutIfEmpty(event.getId(),now);
        log.info("Booking {} ({}) event: {} seats: {}", saved.getBookingRef(), saved.getStatus(),
                event.getName(), request.getSeatsRequired());
        return BookingDto.Response.from(saved);
    }

    public BookingDto.Response cancel(String reference) {
        Booking authCheck = bookingRepository.findByBookingRefWithDetails(reference)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Booking not found: " + reference));
        requireOwnerOrAdmin(authCheck.getUser());
        Long eventId = authCheck.getEvent().getId();


        return lockService.executeWithLock(eventId, () -> tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            Booking booking = bookingRepository.findByBookingRefWithDetails(reference)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Booking not found: " + reference));

            if (booking.getStatus() == BookingStatus.CANCELLED) {
                throw new IllegalStateException("Booking is already cancelled");
            }
            if (booking.getStatus() == BookingStatus.APPLIED) {
                // Withdrawing an application: it never held a seat, so there is nothing to release.
                if (bookingRepository.decideApplication(booking.getId(), BookingStatus.CANCELLED, now) == 0) {
                    throw new IllegalStateException("This application has already been decided");
                }
                return BookingDto.Response.from(bookingRepository.findByBookingRefWithDetails(reference).orElseThrow());
            }
            // Refunds are not automated yet: cancelling a paid booking here would free the seat
            // and keep the money. Unpaid holds (PENDING) and free RSVPs can still be cancelled.
            if (booking.getStatus() == BookingStatus.CONFIRMED && booking.getTotalAmount().signum() > 0) {
                throw new IllegalStateException(
                        "Paid bookings can't be cancelled online yet. Please contact the organizer about a refund.");
            }
            if(!booking.getEvent().getEventDate().isAfter(now)){
                throw new IllegalStateException("Past event bookings cannot be cancelled");
            }
            if (booking.getCheckedInAt() != null) {
                throw new IllegalStateException("This ticket has already been used at the door and cannot be cancelled");
            }
            if(bookingRepository.claimForCancel(booking.getId(),now)==0){
                throw new IllegalStateException("Booking is already cancelled");
            }
            eventRepository.releaseSeats(eventId,booking.getSeatsBooked(),now);
            subEvents.releaseFor(booking.getId(), booking.getSeatsBooked());
            log.info("Booking cancelled: {} seats restored: {}",reference,booking.getSeatsBooked());
            return BookingDto.Response.from(bookingRepository.findByBookingRefWithDetails(reference).orElseThrow());
        }));
    }



    @Transactional(readOnly = true)
    public BookingDto.Response get(String reference) {
        Booking booking = bookingRepository.findByBookingRefWithDetails(reference)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Booking not found: " + reference));
        requireOwnerOrAdmin(booking.getUser());
        return BookingDto.Response.from(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingDto.Response> list(Long userId) {
        Authentication auth = authentication();
        boolean admin = hasAdminRole(auth);
        Long effectiveUserId = userId;
        if (!admin) {
            User currentUser = userRepository.findByEmail(auth.getName().toLowerCase())
                    .orElseThrow(() -> new AccessDeniedException(
                            "Authenticated user no longer exists"));
            if (userId != null && !userId.equals(currentUser.getId())) {
                throw new AccessDeniedException("You cannot view another user's bookings");
            }
            effectiveUserId = currentUser.getId();
        }
        List<Booking> bookings = effectiveUserId == null
                ? bookingRepository.findAllWithDetails()
                : bookingRepository.findByUserIdWithDetails(effectiveUserId);
        return bookings.stream().map(BookingDto.Response::from).toList();
    }

    @Transactional
    public BookingDto.Response confirm(String bookingRef) {
        Booking booking = bookingRepository.findByBookingRefWithDetails(bookingRef)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingRef));
        requireOwnerOrAdmin(booking.getUser());

        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new IllegalStateException("Booking has been cancelled");
        }
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Booking is already confirmed");
        }
        if (booking.getExpiresAt() == null || LocalDateTime.now().isAfter(booking.getExpiresAt())) {
            throw new IllegalStateException("Booking has expired. Please book again.");
        }


        if (bookingRepository.confirmIfActive(booking.getId(), LocalDateTime.now()) == 0) {
            throw new IllegalStateException("Booking has expired or was cancelled. Please book again.");
        }

        Booking saved = bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow();
        log.info("Booking confirmed: {}", bookingRef);
        emailService.sendBookingConfirmation(saved);
        return BookingDto.Response.from(saved);
    }



    private void requireOwnerOrAdmin(User user) {
        Authentication auth = authentication();
        if (!hasAdminRole(auth) &&
                !auth.getName().equalsIgnoreCase(user.getEmail())) {
            throw new AccessDeniedException("You cannot manage another user's booking");
        }
    }

    private Authentication authentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Authentication is required");
        }
        return auth;
    }

    private boolean hasAdminRole(Authentication auth) {
        return auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }
}