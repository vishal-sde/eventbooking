package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.PaymentDto;
import com.eventbooking.entity.*;
import com.eventbooking.job.BookingExpiryJob;
import com.eventbooking.job.PaymentReconciliationJob;
import com.eventbooking.payment.FakePaymentGateway;
import com.eventbooking.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Payments whose browser callback AND webhook were both lost, and refunds that need a retry. */
class PaymentReconciliationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private PaymentReconciliationJob reconciliation;
    @Autowired private PaymentService paymentService;
    @Autowired private BookingService bookingService;
    @Autowired private EventService eventService;
    @Autowired private BookingExpiryJob expiryJob;
    @Autowired private FakePaymentGateway fakeGateway;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AdminPaymentService adminPaymentService;
    @Autowired private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private User user;
    private Long eventId;

    @BeforeEach
    void setUp() {
        long n = System.nanoTime();
        user = userRepository.save(User.builder().name("Recon").email("recon" + n + "@test.com")
                .phone("6" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(Role.USER).emailVerified(true).build());
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
    }

    @AfterEach
    void cleanUp() {
        paymentRepository.deleteAll();
        bookingRepository.deleteAll();
        if (eventId != null) eventRepository.deleteById(eventId);
        userRepository.deleteById(user.getId());
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("money captured with no callback and no webhook: reconciliation confirms the booking")
    void lostWebhookIsRecovered() {
        String ref = newBooking();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        fakeGateway.simulateSilentCapture(order.orderId());
        age(order.orderId(), 20);

        PaymentReconciliationJob.Summary summary = reconciliation.reconcile();

        assertThat(summary.paymentsRecovered()).isGreaterThanOrEqualTo(1);
        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        Payment payment = paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.getProviderPaymentId()).startsWith("pay_fake_");

        // Running again (or a late webhook) changes nothing.
        reconciliation.reconcile();
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("money captured after the seats were released: reconciliation refunds it")
    void lateCaptureIsRefunded() {
        String ref = newBooking();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        Booking booking = bookingRepository.findByBookingRefWithDetails(ref).orElseThrow();
        booking.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        bookingRepository.save(booking);
        expiryJob.releaseExpiredBookings();
        fakeGateway.simulateSilentCapture(order.orderId());
        age(order.orderId(), 20);

        reconciliation.reconcile();

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CANCELLED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    @DisplayName("an order with no captured payment is left open, not failed: UPI can land late")
    void unpaidOrderIsLeftAlone() {
        String ref = newBooking();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        age(order.orderId(), 20);

        reconciliation.reconcile();

        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CREATED);
        assertThat(statusOf(ref)).isEqualTo(BookingStatus.PAYMENT_PENDING);
    }

    @Test
    @DisplayName("fresh orders are left to the browser and webhook")
    void freshOrdersAreSkipped() {
        String ref = newBooking();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        fakeGateway.simulateSilentCapture(order.orderId());

        reconciliation.reconcile();

        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CREATED);
    }

    @Test
    @DisplayName("a failed refund is retried, and shows up as an issue until it succeeds")
    void failedRefundIsRetried() {
        String ref = newBooking();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        Payment payment = paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow();
        payment.setStatus(PaymentStatus.REFUND_FAILED);
        payment.setProviderPaymentId("pay_fake_refundme");
        payment.setFailureReason("Simulated refund failure");
        payment.setUpdatedAt(LocalDateTime.now().minusHours(1));
        paymentRepository.save(payment);

        assertThat(adminPaymentService.issues()).anyMatch(i -> i.paymentId().equals(payment.getId())
                && i.status().equals("REFUND_FAILED") && ref.equals(i.bookingRef()));

        fakeGateway.failNextRefund();
        reconciliation.reconcile();
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUND_FAILED);

        // Retries wait 30 minutes after the last attempt.
        Payment again = paymentRepository.findById(payment.getId()).orElseThrow();
        again.setUpdatedAt(LocalDateTime.now().minusHours(1));
        paymentRepository.save(again);
        reconciliation.reconcile();

        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(adminPaymentService.issues()).noneMatch(i -> i.paymentId().equals(payment.getId()));
    }

    @Test
    @DisplayName("the ledger CSV lists each payment with its event and attendee")
    void ledgerListsPayments() {
        String ref = newBooking();
        paymentService.createOrder(ref);

        String csv = adminPaymentService.ledgerCsv(java.time.LocalDate.now(), java.time.LocalDate.now());

        assertThat(csv).startsWith("\uFEFFCreated,Status,Amount");
        assertThat(csv).contains(ref).contains("Reconciliation Workshop").contains(user.getEmail()).contains("\"1000.00\"");
    }

    private String newBooking() {
        EventDto.Response event = eventService.create(EventDto.CreateRequest.builder()
                .name("Reconciliation Workshop").venue("Hall").eventDate(LocalDateTime.now().plusDays(10))
                .totalSeats(10).ticketPrice(new BigDecimal("500.00")).build(), Actor.admin(1L));
        eventId = event.getId();
        return bookingService.create(BookingDto.CreateRequest.builder()
                .userId(user.getId()).eventId(eventId).seatsRequired(2).build()).getBookingRef();
    }

    /** created_at is not updatable through JPA, so backdate it directly. */
    private void age(String orderId, int minutes) {
        jdbc.sql("UPDATE payments SET created_at = ? WHERE provider_order_id = ?")
                .params(LocalDateTime.now().minusMinutes(minutes), orderId)
                .update();
    }

    private BookingStatus statusOf(String ref) {
        return bookingRepository.findByBookingRefWithDetails(ref).orElseThrow().getStatus();
    }
}
