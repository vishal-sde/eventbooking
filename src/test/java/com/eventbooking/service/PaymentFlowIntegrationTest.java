package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.PaymentDto;
import com.eventbooking.entity.*;
import com.eventbooking.exception.PaymentAfterExpiryException;
import com.eventbooking.exception.PaymentVerificationException;
import com.eventbooking.job.BookingExpiryJob;
import com.eventbooking.payment.FakePaymentGateway;
import com.eventbooking.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired private PaymentService paymentService;
    @Autowired private BookingService bookingService;
    @Autowired private EventService eventService;
    @Autowired private BookingExpiryJob expiryJob;
    @Autowired private FakePaymentGateway fakeGateway;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PaymentWebhookService webhookService;
    @Autowired private ProcessedWebhookRepository processedWebhookRepository;

    private User user;
    private Long eventId;

    @BeforeEach
    void setUp() {
        long n = System.nanoTime();
        user = userRepository.save(User.builder()
                .name("PayUser")
                .email("pay" + n + "@test.com")
                .phone("7" + String.format("%09d", n % 1_000_000_000L))
                .password(passwordEncoder.encode("password123"))
                .role(Role.USER)
                .emailVerified(true)
                .build());
        actAs(user.getEmail());
    }

    @AfterEach
    void cleanUp() {
        processedWebhookRepository.deleteAll();
        paymentRepository.deleteAll();     // payments reference bookings: delete them first
        bookingRepository.deleteAll();
        if (eventId != null) eventRepository.deleteById(eventId);
        userRepository.deleteById(user.getId());
        SecurityContextHolder.clearContext();
    }

    private void actAs(String email) {
        var auth = new UsernamePasswordAuthenticationToken(email, null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.setContext(new SecurityContextImpl(auth));
    }

    /** Creates an event (10 seats) and a 2-seat booking. Returns the booking reference. */
    private String newBooking(String ticketPrice) {
        EventDto.Response event = eventService.create(EventDto.CreateRequest.builder()
                .name("Payment Test Concert")
                .venue("Test Arena")
                .eventDate(LocalDateTime.now().plusDays(30))
                .totalSeats(10)
                .ticketPrice(new BigDecimal(ticketPrice))
                .build(), com.eventbooking.service.Actor.admin(1L));
        eventId = event.getId();
        return bookingService.create(BookingDto.CreateRequest.builder()
                .userId(user.getId()).eventId(eventId).seatsRequired(2).build()).getBookingRef();
    }

    private BookingStatus statusOf(String ref) {
        return bookingRepository.findByBookingRefWithDetails(ref).orElseThrow().getStatus();
    }

    private int availableSeats() {
        return eventRepository.findById(eventId).orElseThrow().getAvailableSeats();
    }

    private PaymentDto.VerifyRequest validPayment(String orderId) {
        String paymentId = "pay_test_" + UUID.randomUUID().toString().substring(0, 8);
        return new PaymentDto.VerifyRequest(orderId, paymentId, FakePaymentGateway.sign(orderId, paymentId));
    }


    @Test
    @DisplayName("happy path: order -> PAYMENT_PENDING, verified payment -> CONFIRMED")
    void happyPath() {
        String ref = newBooking("500.00");

        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        assertThat(order.paymentRequired()).isTrue();
        assertThat(order.amount()).isEqualByComparingTo("1000.00");
        assertThat(statusOf(ref)).isEqualTo(BookingStatus.PAYMENT_PENDING);

        BookingDto.Response confirmed = paymentService.verify(ref, validPayment(order.orderId()));

        assertThat(confirmed.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        Payment payment = paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.getProviderPaymentId()).isNotNull();
        assertThat(availableSeats()).isEqualTo(8);
    }

    @Test
    @DisplayName("an invalid signature is rejected and nothing changes")
    void invalidSignatureRejected() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);

        var forged = new PaymentDto.VerifyRequest(order.orderId(), "pay_forged", "not-a-real-signature");

        assertThatThrownBy(() -> paymentService.verify(ref, forged))
                .isInstanceOf(PaymentVerificationException.class);
        assertThat(statusOf(ref)).isEqualTo(BookingStatus.PAYMENT_PENDING);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CREATED);
    }

    @Test
    @DisplayName("a wrong paid amount is rejected, the payment is marked FAILED, the booking is not confirmed")
    void amountMismatchRejected() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        fakeGateway.simulatePaidAmount(order.orderId(), new BigDecimal("1.00"));

        assertThatThrownBy(() -> paymentService.verify(ref, validPayment(order.orderId())))
                .isInstanceOf(PaymentVerificationException.class);

        assertThat(statusOf(ref)).isNotEqualTo(BookingStatus.CONFIRMED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    @DisplayName("verifying the same payment twice is safe")
    void verifyTwiceIsIdempotent() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        PaymentDto.VerifyRequest request = validPayment(order.orderId());

        paymentService.verify(ref, request);
        BookingDto.Response second = paymentService.verify(ref, request);

        assertThat(second.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(paymentRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("asking for an order twice reuses the same open order")
    void createOrderTwiceReusesOrder() {
        String ref = newBooking("500.00");

        PaymentDto.OrderResponse first = paymentService.createOrder(ref);
        PaymentDto.OrderResponse second = paymentService.createOrder(ref);

        assertThat(second.orderId()).isEqualTo(first.orderId());
        assertThat(paymentRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("payment after the booking expired is refunded automatically")
    void paymentAfterExpiryIsRefunded() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        expireNow(ref);

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CANCELLED);
        assertThat(availableSeats()).isEqualTo(10);   // seats were released

        assertThatThrownBy(() -> paymentService.verify(ref, validPayment(order.orderId())))
                .isInstanceOf(PaymentAfterExpiryException.class);

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CANCELLED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(availableSeats()).isEqualTo(10);   // and were NOT taken again
    }

    @Test
    @DisplayName("a failed automatic refund is persisted as REFUND_FAILED")
    void failedRefundIsPersisted() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        expireNow(ref);
        fakeGateway.failNextRefund();

        assertThatThrownBy(() -> paymentService.verify(ref, validPayment(order.orderId())))
                .isInstanceOf(PaymentAfterExpiryException.class);

        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUND_FAILED);
    }

    @Test
    @DisplayName("another user cannot pay for someone else's booking")
    void otherUserCannotPay() {
        String ref = newBooking("500.00");
        actAs("someone-else@test.com");

        assertThatThrownBy(() -> paymentService.createOrder(ref))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("a free booking is confirmed on creation, with no hold and no payment")
    void freeBookingConfirmsWithoutPayment() {
        String ref = newBooking("0.00");

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(bookingRepository.findByBookingRefWithDetails(ref).orElseThrow().getExpiresAt()).isNull();
        assertThat(paymentRepository.count()).isZero();
        // Nothing left to pay for.
        assertThatThrownBy(() -> paymentService.createOrder(ref)).isInstanceOf(IllegalStateException.class);
        assertThat(paymentRepository.count()).isZero();
    }

    /** Forces the hold to be over, then lets the real expiry job run. */
    private void expireNow(String ref) {
        Booking booking = bookingRepository.findByBookingRefWithDetails(ref).orElseThrow();
        booking.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        bookingRepository.save(booking);
        expiryJob.releaseExpiredBookings();
    }

    private byte[] webhookBody(String eventId, String type, String orderId, String paymentId, String amount) {
        return String.format(
                "{\"eventId\":\"%s\",\"type\":\"%s\",\"orderId\":\"%s\",\"paymentId\":\"%s\","
                        + "\"amount\":%s,\"currency\":\"INR\"}",
                eventId, type, orderId, paymentId, amount).getBytes(StandardCharsets.UTF_8);
    }

    private void deliver(String eventId, String type, String orderId, String paymentId, String amount) {
        byte[] body = webhookBody(eventId, type, orderId, paymentId, amount);
        webhookService.handle(body, Map.of("x-fake-signature", FakePaymentGateway.signWebhook(body)));
    }

    private String newEventId() {
        return "evt_" + UUID.randomUUID();
    }

    @Test
    @DisplayName("webhook confirms the booking even if the browser never calls verify")
    void webhookConfirmsBooking() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);

        deliver(newEventId(), "payment.captured", order.orderId(), "pay_wh_1", "1000.00");

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        Payment payment = paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.getProviderPaymentId()).isEqualTo("pay_wh_1");
    }

    @Test
    @DisplayName("a webhook with an invalid signature is rejected and changes nothing")
    void webhookWithInvalidSignatureRejected() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        byte[] body = webhookBody(newEventId(), "payment.captured", order.orderId(), "pay_wh_2", "1000.00");

        assertThatThrownBy(() -> webhookService.handle(body, Map.of("x-fake-signature", "forged")))
                .isInstanceOf(PaymentVerificationException.class);

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.PAYMENT_PENDING);
    }

    @Test
    @DisplayName("the same webhook delivered twice is processed once")
    void duplicateWebhookIgnored() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        String eventId = newEventId();

        deliver(eventId, "payment.captured", order.orderId(), "pay_wh_3", "1000.00");
        deliver(eventId, "payment.captured", order.orderId(), "pay_wh_3", "1000.00");

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(processedWebhookRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("webhook first, then the browser's verify: verify just returns the confirmed booking")
    void webhookThenVerify() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        String paymentId = "pay_wh_4";

        deliver(newEventId(), "payment.captured", order.orderId(), paymentId, "1000.00");
        BookingDto.Response response = paymentService.verify(ref, new PaymentDto.VerifyRequest(
                order.orderId(), paymentId, FakePaymentGateway.sign(order.orderId(), paymentId)));

        assertThat(response.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(paymentRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("verify first, then the webhook: the webhook changes nothing")
    void verifyThenWebhook() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        PaymentDto.VerifyRequest request = validPayment(order.orderId());

        paymentService.verify(ref, request);
        deliver(newEventId(), "payment.captured", order.orderId(), request.paymentId(), "1000.00");

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("a webhook for a payment that arrives after expiry is refunded (and acknowledged)")
    void webhookAfterExpiryRefunds() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        expireNow(ref);

        deliver(newEventId(), "payment.captured", order.orderId(), "pay_wh_5", "1000.00");   // must not throw

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.CANCELLED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(availableSeats()).isEqualTo(10);
    }

    @Test
    @DisplayName("a webhook with the wrong amount marks the payment FAILED and does not confirm")
    void webhookWithWrongAmount() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);

        deliver(newEventId(), "payment.captured", order.orderId(), "pay_wh_6", "1.00");      // must not throw

        assertThat(statusOf(ref)).isNotEqualTo(BookingStatus.CONFIRMED);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    @DisplayName("a webhook for an unknown order is ignored")
    void webhookForUnknownOrderIgnored() {
        deliver(newEventId(), "payment.captured", "order_does_not_exist", "pay_wh_7", "1000.00");

        assertThat(paymentRepository.count()).isZero();
    }

    @Test
    @DisplayName("a payment.failed webhook changes nothing: the user can retry the same order")
    void paymentFailedWebhookChangesNothing() {
        String ref = newBooking("500.00");
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);

        deliver(newEventId(), "payment.failed", order.orderId(), "pay_wh_8", "1000.00");

        assertThat(statusOf(ref)).isEqualTo(BookingStatus.PAYMENT_PENDING);
        assertThat(paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CREATED);
    }
}