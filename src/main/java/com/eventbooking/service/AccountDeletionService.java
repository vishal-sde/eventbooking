package com.eventbooking.service;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.repository.WishlistRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Self-service account deletion. The user row stays (bookings, reviews and payments point at it and
 * organizers' past records must stay consistent) but everything that identifies the person is
 * erased: name, email, phone, password, registration answers and the wishlist. Changing the email
 * also kills every token they hold, because tokens are checked against the user found by email.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountDeletionService {

    public static final String CONFIRMATION = "DELETE";
    static final String DELETED_EMAIL_DOMAIN = "@deleted.invalid";

    private static final Set<BookingStatus> CANCELLABLE =
            Set.of(BookingStatus.PENDING, BookingStatus.CONFIRMED, BookingStatus.APPLIED);

    private final UserRepository userRepository;
    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final WishlistRepository wishlistRepository;
    private final com.eventbooking.repository.OrganizerEarningRepository earningRepository;
    private final com.eventbooking.repository.PayoutRepository payoutRepository;
    private final com.eventbooking.repository.PayoutProfileRepository payoutProfileRepository;
    private final BookingService bookingService;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate tx;

    public void delete(String email, String confirmation) {
        if (!CONFIRMATION.equals(confirmation == null ? null : confirmation.trim())) {
            throw new IllegalArgumentException("Type DELETE to confirm");
        }
        User user = userRepository.findByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new AccessDeniedException("Account not found"));
        if (user.getRole() == Role.ADMIN) {
            throw new IllegalStateException("Admin accounts can't be deleted from the app");
        }
        LocalDateTime now = LocalDateTime.now();
        if (eventRepository.countUpcomingForOrganizer(user.getId(), now) > 0) {
            throw new IllegalStateException(
                    "You're organizing upcoming events. Cancel them first, so your attendees are told.");
        }

        // Money still owed either way must be settled first, or the payout details we'd need are gone.
        if (payoutRepository.existsByOrganizerIdAndStatus(user.getId(), com.eventbooking.entity.PayoutStatus.PENDING)) {
            throw new IllegalStateException("A payout to you is being processed. Delete your account once it has arrived.");
        }
        java.math.BigDecimal unsettled = earningRepository.findByOrganizerIdAndPayoutIdIsNull(user.getId()).stream()
                .map(com.eventbooking.entity.OrganizerEarning::getNet)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        if (unsettled.signum() != 0) {
            throw new IllegalStateException("Your ticket earnings haven't been settled yet. "
                    + "Contact support to settle them before deleting your account.");
        }
        List<Booking> upcoming = bookingRepository.findByUserIdWithDetails(user.getId()).stream()
                .filter(b -> b.getEvent().getEventDate().isAfter(now))
                .filter(b -> b.getCheckedInAt() == null)
                .toList();
        boolean moneyInvolved = upcoming.stream().anyMatch(b ->
                b.getStatus() == BookingStatus.PAYMENT_PENDING
                        || (b.getStatus() == BookingStatus.CONFIRMED && b.getTotalAmount().signum() > 0));
        if (moneyInvolved) {
            throw new IllegalStateException(
                    "You have paid tickets for upcoming events. Contact the organizer about a refund before deleting your account.");
        }

        // Free seats go back to the event, under the same per-event lock as a normal cancel.
        for (Booking booking : upcoming) {
            if (CANCELLABLE.contains(booking.getStatus())) {
                try {
                    bookingService.cancel(booking.getBookingRef());
                } catch (IllegalStateException alreadyGone) {
                    // Expired, decided or cancelled meanwhile: nothing left to release.
                }
            }
        }

        tx.executeWithoutResult(status -> {
            // Bulk updates first: they clear the persistence context, so load the user after them.
            bookingRepository.clearAnswersForUser(user.getId());
            bookingRepository.deleteAwardsForUser(user.getId());
            bookingRepository.clearCertificateCodesForUser(user.getId());
            wishlistRepository.deleteAllForUser(user.getId());
            // Everything is settled (checked above), so the bank account and PAN are no longer needed.
            payoutProfileRepository.findByUserId(user.getId()).ifPresent(payoutProfileRepository::delete);
            User fresh = userRepository.findById(user.getId()).orElseThrow();
            fresh.setName("Deleted user");
            fresh.setEmail("deleted-" + fresh.getId() + DELETED_EMAIL_DOMAIN);
            fresh.setPhone("");
            fresh.setHostName(null);
            fresh.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
            fresh.setEmailVerified(false);
            fresh.setRole(Role.USER);
            fresh.setTokenVersion(fresh.getTokenVersion() + 1);
            userRepository.save(fresh);
        });
        log.info("Account {} deleted by its owner", user.getId());
    }
}
