package com.eventbooking.service;

import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.PaymentDto;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import com.eventbooking.exception.PaymentAfterExpiryException;
import com.eventbooking.exception.PaymentVerificationException;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.payment.PaymentGateway;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

/**
 * Deliberately NOT @Transactional: the provider is called outside any database transaction,
 * and each database step commits on its own through the TransactionTemplate.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private enum Outcome { CONFIRMED, ALREADY_PROCESSED, LATE }

    private final PaymentGateway gateway;
    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final EmailService emailService;
    private final SettlementLedger ledger;
    private final TransactionTemplate tx;

    @Value("${app.payments.currency:INR}")
    private String currency;

    @Value("${app.payments.hold-minutes:10}")
    private int holdMinutes;

    // ── 1. create (or reuse) a payment order ─────────────────────────────────

    public PaymentDto.OrderResponse createOrder(String bookingRef) {
        Booking booking = loadAuthorized(bookingRef);
        LocalDateTime now = LocalDateTime.now();
        requirePayable(booking, now);

        if (booking.getTotalAmount().signum() == 0) {
            return confirmFreeBooking(booking);
        }

        // A retry (declined card, closed popup) reuses the open order instead of creating a new one.
        Payment payment = paymentRepository
                .findFirstByBookingIdAndStatusOrderByIdDesc(booking.getId(), PaymentStatus.CREATED)
                .orElse(null);

        if (payment == null) {
            PaymentGateway.ProviderOrder order =
                    gateway.createOrder(booking.getBookingRef(), booking.getTotalAmount(), currency);
            // Save the payment and move the booking in ONE transaction: both happen or neither.
            payment = tx.execute(status -> {
                Payment saved = paymentRepository.save(Payment.builder()
                        .bookingId(booking.getId())
                        .provider(gateway.name())
                        .providerOrderId(order.orderId())
                        .amount(booking.getTotalAmount())
                        .currency(currency)
                        .status(PaymentStatus.CREATED)
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
                beginPayment(booking.getId(), now);
                return saved;
            });
        } else {
            tx.executeWithoutResult(status -> beginPayment(booking.getId(), now));
        }

        Booking fresh = bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow();
        return new PaymentDto.OrderResponse(payment.getId(), bookingRef, true, gateway.name(),
                gateway.publicKey(), payment.getProviderOrderId(), payment.getAmount(),
                payment.getCurrency(), fresh.getExpiresAt());
    }

    // ── 2a. the browser reports a finished payment ───────────────────────────

    public BookingDto.Response verify(String bookingRef, PaymentDto.VerifyRequest request) {
        Booking booking = loadAuthorized(bookingRef);

        Payment payment = paymentRepository.findByProviderOrderId(request.orderId())
                .filter(p -> p.getBookingId().equals(booking.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found for this booking"));

        // Replay of a request we (or the webhook) already handled: answer with the current state.
        if (payment.getStatus() == PaymentStatus.SUCCEEDED
                && request.paymentId().equals(payment.getProviderPaymentId())
                && booking.getStatus() == BookingStatus.CONFIRMED) {
            return BookingDto.Response.from(booking);
        }
        if (payment.getStatus() != PaymentStatus.CREATED) {
            throw new IllegalStateException("This payment order is already " + payment.getStatus());
        }

        // Is this a genuine payment for this order? (signature; throws if not)
        PaymentGateway.VerifiedPayment verified =
                gateway.verifyPayment(request.orderId(), request.paymentId(), request.signature());

        Outcome outcome = settle(payment, bookingRef, verified);
        if (outcome == Outcome.LATE) {
            throw new PaymentAfterExpiryException(
                    "Your payment arrived after the booking expired and the seats were released. "
                            + "A refund has been initiated.");
        }
        return BookingDto.Response.from(bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow());
    }

    // ── 2b. the provider reports a captured payment (webhook) ────────────────

    /** Called with data from a signature-checked webhook. No user is logged in here. */
    public void handleCaptured(PaymentGateway.VerifiedPayment captured) {
        Payment payment = paymentRepository.findByProviderOrderId(captured.orderId()).orElse(null);
        if (payment == null) {
            log.warn("Webhook for unknown order {}: ignoring", captured.orderId());
            return;
        }
        if (payment.getStatus() != PaymentStatus.CREATED) {
            log.info("Webhook for order {}: payment already {}, nothing to do",
                    captured.orderId(), payment.getStatus());
            return;
        }
        Booking booking = bookingRepository.findById(payment.getBookingId()).orElseThrow();
        try {
            Outcome outcome = settle(payment, booking.getBookingRef(), captured);
            if (outcome == Outcome.LATE) {
                log.warn("Webhook payment {} arrived after booking {} expired: refund attempted",
                        captured.paymentId(), booking.getBookingRef());
            }
        } catch (PaymentVerificationException e) {
            // Amount mismatch: settle() already marked the payment FAILED. Retrying cannot fix it.
            log.error("Webhook payment {} rejected: {}", captured.paymentId(), e.getMessage());
        }
    }

    // ── 3. reconciliation: retry a refund that failed earlier ────────────────

    /**
     * Claims a REFUND_FAILED payment and tries the refund again. Returns true if the money went
     * back. The claim is an atomic status change, so two app instances never refund the same row.
     */
    public boolean retryRefund(Payment payment) {
        if (payment.getProviderPaymentId() == null) {
            log.error("Payment {} is REFUND_FAILED without a provider payment id: refund by hand", payment.getId());
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        Integer claimed = tx.execute(status -> paymentRepository.transition(payment.getId(),
                PaymentStatus.REFUND_FAILED, PaymentStatus.REFUND_PENDING, "Retrying refund", now));
        if (claimed == null || claimed == 0) {
            return false;
        }
        try {
            String refundId = gateway.refund(payment.getProviderPaymentId(), payment.getAmount(), payment.getCurrency());
            tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                    PaymentStatus.REFUND_PENDING, PaymentStatus.REFUNDED, truncate("refund " + refundId), LocalDateTime.now()));
            log.info("Refund retry succeeded for payment {}: {}", payment.getId(), refundId);
            return true;
        } catch (RuntimeException e) {
            log.error("Refund retry failed for payment {} (provider payment {}): {}",
                    payment.getId(), payment.getProviderPaymentId(), e.getMessage());
            tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                    PaymentStatus.REFUND_PENDING, PaymentStatus.REFUND_FAILED, truncate(e.getMessage()), LocalDateTime.now()));
            return false;
        }
    }

    // ── shared settlement ────────────────────────────────────────────────────

    /** Checks the amount, then records the payment and confirms the booking atomically. */
    private Outcome settle(Payment payment, String bookingRef, PaymentGateway.VerifiedPayment verified) {
        if (verified.amount().compareTo(payment.getAmount()) != 0
                || !verified.currency().equals(payment.getCurrency())) {
            String reason = truncate("AMOUNT_MISMATCH expected " + payment.getAmount() + " "
                    + payment.getCurrency() + " got " + verified.amount() + " " + verified.currency());
            tx.executeWithoutResult(status -> paymentRepository.transition(
                    payment.getId(), PaymentStatus.CREATED, PaymentStatus.FAILED, reason, LocalDateTime.now()));
            log.error("Payment {} for booking {}: {}", payment.getId(), bookingRef, reason);
            throw new PaymentVerificationException("The amount paid does not match the booking total");
        }

        LocalDateTime now = LocalDateTime.now();
        Outcome outcome = tx.execute(status -> {
            if (paymentRepository.markSucceeded(payment.getId(), verified.paymentId(), now) == 0) {
                return Outcome.ALREADY_PROCESSED;      // a parallel request got there first
            }
            if (verified.fee() != null) {
                paymentRepository.setGatewayFee(payment.getId(), verified.fee());
            }
            if (bookingRepository.confirmPaid(payment.getBookingId()) == 1) {
                ledger.recordSale(payment, verified.fee());   // same transaction: no sale without a ledger line
                return Outcome.CONFIRMED;
            }
            return Outcome.LATE;                       // booking was cancelled/expired and seats released
        });

        if (outcome == Outcome.LATE) {
            refundLatePayment(payment, verified);
        } else if (outcome == Outcome.CONFIRMED) {
            log.info("Booking {} confirmed by payment {}", bookingRef, verified.paymentId());
            emailService.sendBookingConfirmation(
                    bookingRepository.findByBookingRefWithDetails(bookingRef).orElseThrow());
        }
        return outcome;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private void beginPayment(Long bookingId, LocalDateTime now) {
        int moved = bookingRepository.beginPayment(bookingId, now, now.plusMinutes(holdMinutes));
        if (moved == 0) {
            // Either it is already PAYMENT_PENDING (fine) or it is no longer payable.
            Booking current = bookingRepository.findById(bookingId).orElseThrow();
            boolean stillHeld = current.getExpiresAt() != null && current.getExpiresAt().isAfter(now);
            if (current.getStatus() != BookingStatus.PAYMENT_PENDING || !stillHeld) {
                throw new IllegalStateException("This booking can no longer be paid. Please book again.");
            }
        }
    }

    private PaymentDto.OrderResponse confirmFreeBooking(Booking booking) {
        Integer updated = tx.execute(status -> bookingRepository.confirmPaid(booking.getId()));
        if (updated == null || updated == 0) {
            throw new IllegalStateException("This booking can no longer be confirmed. Please book again.");
        }
        Booking fresh = bookingRepository.findByBookingRefWithDetails(booking.getBookingRef()).orElseThrow();
        emailService.sendBookingConfirmation(fresh);
        return new PaymentDto.OrderResponse(null, booking.getBookingRef(), false, gateway.name(),
                gateway.publicKey(), null, booking.getTotalAmount(), currency, null);
    }

    private void refundLatePayment(Payment payment, PaymentGateway.VerifiedPayment verified) {
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                PaymentStatus.SUCCEEDED, PaymentStatus.REFUND_PENDING,
                "Booking expired before payment completed", now));
        try {
            String refundId = gateway.refund(verified.paymentId(), payment.getAmount(), payment.getCurrency());
            tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                    PaymentStatus.REFUND_PENDING, PaymentStatus.REFUNDED, truncate("refund " + refundId), now));
        } catch (RuntimeException e) {
            // Money was taken and could not be returned automatically: persist the state so it can be handled.
            log.error("REFUND FAILED for payment {} (provider payment {}) - manual action needed: {}",
                    payment.getId(), verified.paymentId(), e.getMessage());
            tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                    PaymentStatus.REFUND_PENDING, PaymentStatus.REFUND_FAILED, truncate(e.getMessage()), now));
        }
    }

    private void requirePayable(Booking booking, LocalDateTime now) {
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Booking is already confirmed");
        }
        if (booking.getStatus() != BookingStatus.PENDING && booking.getStatus() != BookingStatus.PAYMENT_PENDING) {
            throw new IllegalStateException("Booking is " + booking.getStatus() + " and cannot be paid");
        }
        if (booking.getExpiresAt() == null || !booking.getExpiresAt().isAfter(now)) {
            throw new IllegalStateException("Booking has expired. Please book again.");
        }
    }

    private Booking loadAuthorized(String bookingRef) {
        Booking booking = bookingRepository.findByBookingRefWithDetails(bookingRef)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingRef));
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Authentication is required");
        }
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!admin && !auth.getName().equalsIgnoreCase(booking.getUser().getEmail())) {
            throw new AccessDeniedException("You cannot manage another user's booking");
        }
        return booking;
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() <= 255 ? s : s.substring(0, 255);
    }
}