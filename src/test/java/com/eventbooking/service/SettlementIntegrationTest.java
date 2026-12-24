package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.PaymentDto;
import com.eventbooking.dto.SettlementDto;
import com.eventbooking.entity.*;
import com.eventbooking.payment.FakePaymentGateway;
import com.eventbooking.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Organizer settlements end to end, on real MySQL: verification, the ledger, refunds on
 * cancellation, payout creation (race-safe), paid and cancelled payouts.
 *
 * Numbers used throughout: 2 seats x Rs 500 = Rs 1000 gross; the fake gateway's fee is
 * 2.36% = Rs 23.60; default commission 2% = Rs 20.00; organizer net = Rs 956.40.
 */
class SettlementIntegrationTest extends AbstractIntegrationTest {

    @Autowired private SettlementService settlements;
    @Autowired private PayoutProfileService profiles;
    @Autowired private PaymentService paymentService;
    @Autowired private BookingService bookingService;
    @Autowired private EventService eventService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private OrganizerEarningRepository earningRepository;
    @Autowired private PayoutRepository payoutRepository;
    @Autowired private PayoutProfileRepository profileRepository;
    @Autowired private JdbcClient jdbc;
    @Autowired private SettlementLedger ledger;
    @Autowired private AccountDeletionService accountDeletion;
    @Autowired private com.eventbooking.security.SensitiveDataCipher cipher;

    private User organizer;
    private User attendee;
    private Long eventId;
    private static final Long ADMIN = 1L;

    @BeforeEach
    void setUp() {
        organizer = user("org", Role.ORGANIZER);
        attendee = user("buyer", Role.USER);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        earningRepository.deleteAll();
        payoutRepository.deleteAll();
        paymentRepository.deleteAll();
        bookingRepository.deleteAll();
        if (eventId != null) eventRepository.deleteById(eventId);
        profileRepository.findByUserId(organizer.getId()).ifPresent(profileRepository::delete);
        userRepository.deleteById(attendee.getId());
        userRepository.deleteById(organizer.getId());
    }

    @Test
    @DisplayName("a paid booking records gross, Razorpay's actual fee, commission and the organizer's net")
    void saleIsRecordedWithFeeAndCommission() {
        verifiedBankProfile();
        Payment payment = paidBooking(LocalDateTime.now().plusDays(5));

        assertThat(payment.getGatewayFee()).isEqualByComparingTo("23.60");
        OrganizerEarning sale = earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.SALE).orElseThrow();
        assertThat(sale.getOrganizerId()).isEqualTo(organizer.getId());
        assertThat(sale.getGross()).isEqualByComparingTo("1000.00");
        assertThat(sale.getGatewayFee()).isEqualByComparingTo("23.60");
        assertThat(sale.getCommission()).isEqualByComparingTo("20.00");
        assertThat(sale.getCommissionBps()).isEqualTo(200);
        assertThat(sale.getNet()).isEqualByComparingTo("956.40");

        // The event hasn't happened yet: the money is pending, not payable.
        SettlementDto.Totals totals = settlements.organizerSummary(organizer.getId()).totals();
        assertThat(totals.pending()).isEqualByComparingTo("956.40");
        assertThat(totals.available()).isEqualByComparingTo("0.00");
        assertThatThrownBy(() -> settlements.createPayout(organizer.getId(), ADMIN, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Nothing to pay");
    }

    @Test
    @DisplayName("payout lifecycle: payable after the hold, one payout claims it, marked paid with a UTR")
    void payoutLifecycle() {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        eventIsOver();

        SettlementDto.Summary summary = settlements.organizerSummary(organizer.getId());
        assertThat(summary.totals().available()).isEqualByComparingTo("956.40");
        assertThat(summary.events()).singleElement().satisfies(e -> {
            assertThat(e.paidBookings()).isEqualTo(1);
            assertThat(e.net()).isEqualByComparingTo("956.40");
        });

        SettlementDto.PayoutLine payout = settlements.createPayout(organizer.getId(), ADMIN, "December");
        assertThat(payout.amount()).isEqualByComparingTo("956.40");
        assertThat(payout.entryCount()).isEqualTo(1);
        assertThat(payout.status()).isEqualTo("PENDING");
        assertThat(payout.destinationMasked()).isEqualTo("HDFC0001234 XXXX6789");

        // Nothing left for a second payout.
        assertThatThrownBy(() -> settlements.createPayout(organizer.getId(), ADMIN, null))
                .isInstanceOf(IllegalStateException.class);

        // The admin sees the full account number to make the transfer.
        SettlementDto.PayoutDetail detail = settlements.payoutDetail(payout.id(), ADMIN);
        assertThat(detail.destination().accountNumber()).isEqualTo("123456789");
        assertThat(detail.destination().ifsc()).isEqualTo("HDFC0001234");

        settlements.markPaid(payout.id(), "UTR123456789", null);
        SettlementDto.Totals totals = settlements.organizerSummary(organizer.getId()).totals();
        assertThat(totals.paidOut()).isEqualByComparingTo("956.40");
        assertThat(totals.available()).isEqualByComparingTo("0.00");
        assertThat(totals.inPayout()).isEqualByComparingTo("0.00");
        assertThatThrownBy(() -> settlements.markPaid(payout.id(), "AGAIN", null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(settlements.payoutCsv(payout.id())).contains("SALE").contains("\"956.40\"");
    }

    @Test
    @DisplayName("cancelling a payout puts its earnings back")
    void cancelledPayoutReleasesEarnings() {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        eventIsOver();
        SettlementDto.PayoutLine first = settlements.createPayout(organizer.getId(), ADMIN, null);

        settlements.cancelPayout(first.id());

        assertThat(settlements.organizerSummary(organizer.getId()).totals().available()).isEqualByComparingTo("956.40");
        SettlementDto.PayoutLine second = settlements.createPayout(organizer.getId(), ADMIN, null);
        assertThat(second.amount()).isEqualByComparingTo("956.40");
        assertThatThrownBy(() -> settlements.cancelPayout(first.id())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("two admins creating a payout at the same moment: exactly one gets the money")
    void concurrentPayoutsDontDoublePay() throws Exception {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        eventIsOver();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> attempt = () -> {
            start.await();
            try {
                settlements.createPayout(organizer.getId(), ADMIN, null);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        };
        Future<Boolean> a = pool.submit(attempt);
        Future<Boolean> b = pool.submit(attempt);
        start.countDown();
        int succeeded = (a.get(30, TimeUnit.SECONDS) ? 1 : 0) + (b.get(30, TimeUnit.SECONDS) ? 1 : 0);
        pool.shutdown();

        assertThat(succeeded).isEqualTo(1);
        assertThat(payoutRepository.findByOrganizerIdOrderByCreatedAtDesc(organizer.getId()))
                .singleElement().satisfies(p -> assertThat(p.getAmount()).isEqualByComparingTo("956.40"));
    }

    @Test
    @DisplayName("cancelling an event refunds paid tickets and reverses the sale; the organizer bears the fee")
    void cancelledEventIsRefundedAndReversed() {
        verifiedBankProfile();
        Payment payment = paidBooking(LocalDateTime.now().plusDays(5));

        eventService.cancel(eventId, Actor.admin(ADMIN));

        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        OrganizerEarning reversal = earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.REVERSAL).orElseThrow();
        assertThat(reversal.getGross()).isEqualByComparingTo("-1000.00");
        assertThat(reversal.getCommission()).isEqualByComparingTo("-20.00");
        assertThat(reversal.getNet()).isEqualByComparingTo("-980.00");
        SettlementDto.Totals totals = settlements.organizerSummary(organizer.getId()).totals();
        assertThat(totals.net()).isEqualByComparingTo("-23.60");          // Razorpay keeps its fee
        assertThat(totals.available()).isEqualByComparingTo("-23.60");    // cancelled: settled immediately
        assertThatThrownBy(() -> settlements.createPayout(organizer.getId(), ADMIN, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("organizers need verified payout details to sell paid tickets; free events never do")
    void paidEventsNeedVerifiedPayoutDetails() {
        Actor org = Actor.of(organizer.getId());
        EventDto.Response free = eventService.create(eventRequest("0.00", LocalDateTime.now().plusDays(4)), org);
        eventId = free.getId();
        assertThatThrownBy(() -> eventService.create(eventRequest("299.00", LocalDateTime.now().plusDays(4)), org))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("payout details");

        bankProfile();   // submitted but not yet verified
        assertThatThrownBy(() -> eventService.create(eventRequest("299.00", LocalDateTime.now().plusDays(4)), org))
                .isInstanceOf(IllegalStateException.class);

        profiles.verify(organizer.getId(), ADMIN);
        EventDto.Response paid = eventService.create(eventRequest("299.00", LocalDateTime.now().plusDays(4)), org);
        eventRepository.deleteById(paid.getId());
    }

    @Test
    @DisplayName("bank details are encrypted at rest, masked everywhere, and re-checked after any edit")
    void payoutDetailsAreProtected() {
        verifiedBankProfile();

        String stored = jdbc.sql("SELECT CONCAT(pan_encrypted, '|', account_encrypted) FROM organizer_payout_profiles WHERE user_id = ?")
                .param(organizer.getId()).query(String.class).single();
        assertThat(stored).doesNotContain("123456789").doesNotContain("ABCDE1234F").startsWith("v1:");
        SettlementDto.Profile view = profiles.get(organizer.getId()).orElseThrow();
        assertThat(view.accountMasked()).isEqualTo("XXXX6789");
        assertThat(view.panMasked()).isEqualTo("XXXXXX234F");
        assertThat(view.status()).isEqualTo("VERIFIED");

        // Switching to UPI sends the profile back for review: payouts can't be redirected silently.
        SettlementDto.Profile edited = profiles.submit(organizer.getId(), new SettlementDto.ProfileRequest(
                "Priya Shah", "ABCDE1234F", PayoutMethod.UPI, null, null, null, "priya.shah@okhdfcbank"));
        assertThat(edited.status()).isEqualTo("PENDING_REVIEW");
        assertThat(edited.upiMasked()).isEqualTo("prXXXX@okhdfcbank");
        assertThat(edited.accountMasked()).isNull();

        assertThatThrownBy(() -> profiles.submit(organizer.getId(), new SettlementDto.ProfileRequest(
                "Priya Shah", "NOTAPAN", PayoutMethod.UPI, null, null, null, "priya@okhdfcbank")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PAN");
        assertThatThrownBy(() -> profiles.submit(organizer.getId(), new SettlementDto.ProfileRequest(
                "Priya Shah", "ABCDE1234F", PayoutMethod.BANK, "Priya", "12", "HDFC0001234", null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("account");
    }

    @Test
    @DisplayName("a per-organizer commission applies to new sales")
    void commissionOverride() {
        verifiedBankProfile();
        assertThat(settlements.setCommission(organizer.getId(), 5.0)).isEqualTo(5.0);

        Payment payment = paidBooking(LocalDateTime.now().plusDays(5));

        OrganizerEarning sale = earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.SALE).orElseThrow();
        assertThat(sale.getCommission()).isEqualByComparingTo("50.00");
        assertThat(sale.getNet()).isEqualByComparingTo("926.40");
        assertThat(settlements.balances()).anyMatch(b -> b.organizerId().equals(organizer.getId())
                && b.customCommission() && b.commissionPercent() == 5.0 && b.profileStatus().equals("VERIFIED"));
        assertThatThrownBy(() -> settlements.setCommission(organizer.getId(), 80.0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("moving the event date earlier doesn't release the money sooner")
    void movingTheEventEarlierDoesNotReleaseMoney() {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));

        moveEventTo(LocalDateTime.now().minusDays(30));   // an organizer "rescheduling" into the past

        SettlementDto.Summary summary = settlements.organizerSummary(organizer.getId());
        assertThat(summary.totals().available()).isEqualByComparingTo("0.00");
        assertThat(summary.totals().pending()).isEqualByComparingTo("956.40");
        assertThat(summary.holdDays()).isEqualTo(7);   // new organizer: longer hold
        assertThatThrownBy(() -> settlements.createPayout(organizer.getId(), ADMIN, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("the hold drops to the normal length once a first payout has been paid")
    void holdShortensAfterFirstPaidPayout() {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        assertThat(ledger.holdDaysFor(organizer.getId())).isEqualTo(7);
        eventIsOver();
        SettlementDto.PayoutLine payout = settlements.createPayout(organizer.getId(), ADMIN, null);
        assertThat(ledger.holdDaysFor(organizer.getId())).isEqualTo(7);   // pending isn't paid

        settlements.markPaid(payout.id(), "UTR1", null);

        assertThat(ledger.holdDaysFor(organizer.getId())).isEqualTo(2);
    }

    @Test
    @DisplayName("a pending payout keeps the account verified at creation; details can't change meanwhile")
    void payoutKeepsTheVerifiedAccount() {
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        eventIsOver();
        SettlementDto.PayoutLine payout = settlements.createPayout(organizer.getId(), ADMIN, null);

        // Someone in the organizer's account tries to redirect the money:
        assertThatThrownBy(() -> profiles.submit(organizer.getId(), new SettlementDto.ProfileRequest(
                "Priya Shah", "ABCDE1234F", PayoutMethod.BANK, "Mallory", "999999999", "ICIC0000001", null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("being processed");
        // ...or the row is changed behind the app's back: the payout still shows the verified account.
        PayoutProfile profile = profileRepository.findByUserId(organizer.getId()).orElseThrow();
        profile.setAccountEncrypted(cipher.encrypt("999999999"));
        profile.setStatus(PayoutProfileStatus.PENDING_REVIEW);
        profileRepository.save(profile);

        assertThat(settlements.payoutDetail(payout.id(), ADMIN).destination().accountNumber()).isEqualTo("123456789");

        settlements.markPaid(payout.id(), "UTR2", null);
        String snapshot = jdbc.sql("SELECT destination_encrypted FROM payouts WHERE id = ?")
                .param(payout.id()).query(String.class).optional().orElse(null);
        assertThat(snapshot).as("bank details are not kept once paid").isNull();
    }

    @Test
    @DisplayName("an organizer can't delete their account while money is unsettled; afterwards bank details go")
    void accountDeletionWaitsForSettlement() {
        organizer.setHostName("Priya's Pottery");
        userRepository.save(organizer);
        verifiedBankProfile();
        paidBooking(LocalDateTime.now().plusDays(5));
        eventIsOver();

        assertThatThrownBy(() -> accountDeletion.delete(organizer.getEmail(), "DELETE"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("earnings");
        SettlementDto.PayoutLine payout = settlements.createPayout(organizer.getId(), ADMIN, null);
        assertThatThrownBy(() -> accountDeletion.delete(organizer.getEmail(), "DELETE"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("payout");

        settlements.markPaid(payout.id(), "UTR3", null);
        accountDeletion.delete(organizer.getEmail(), "DELETE");

        User deleted = userRepository.findById(organizer.getId()).orElseThrow();
        assertThat(deleted.getHostName()).isNull();
        assertThat(profileRepository.findByUserId(organizer.getId())).isEmpty();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private void bankProfile() {
        profiles.submit(organizer.getId(), new SettlementDto.ProfileRequest(
                "Priya Shah", "abcde1234f", PayoutMethod.BANK, "Priya Shah", "1234 56789", "hdfc0001234", null));
    }

    private void verifiedBankProfile() {
        bankProfile();
        profiles.verify(organizer.getId(), ADMIN);
    }

    /** The organizer's event (approved), 2 seats at Rs 500 booked and paid by the attendee. */
    private Payment paidBooking(LocalDateTime eventDate) {
        eventId = eventService.create(eventRequest("500.00", eventDate), Actor.admin(organizer.getId())).getId();
        actAs(attendee);
        String ref = bookingService.create(BookingDto.CreateRequest.builder()
                .userId(attendee.getId()).eventId(eventId).seatsRequired(2).build()).getBookingRef();
        PaymentDto.OrderResponse order = paymentService.createOrder(ref);
        String paymentId = "pay_test_" + UUID.randomUUID().toString().substring(0, 8);
        paymentService.verify(ref, new PaymentDto.VerifyRequest(order.orderId(), paymentId,
                FakePaymentGateway.sign(order.orderId(), paymentId)));
        return paymentRepository.findByProviderOrderId(order.orderId()).orElseThrow();
    }

    private EventDto.CreateRequest eventRequest(String price, LocalDateTime when) {
        return EventDto.CreateRequest.builder().name("Settlement Workshop").venue("Hall").city("Pune")
                .eventDate(when).totalSeats(20).ticketPrice(new BigDecimal(price)).build();
    }

    /** The event took place long enough ago, and its earnings' payout date has passed. */
    private void eventIsOver() {
        moveEventTo(LocalDateTime.now().minusDays(10));   // past even the 7-day new-organizer hold
        jdbc.sql("UPDATE organizer_earnings SET payable_after = ? WHERE organizer_id = ?")
                .params(LocalDateTime.now().minusDays(1), organizer.getId()).update();
    }

    private void moveEventTo(LocalDateTime when) {
        Event event = eventRepository.findById(eventId).orElseThrow();
        event.setEventDate(when);
        eventRepository.save(event);
    }

    private void actAs(User user) {
        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())))));
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        return userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("5" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
    }
}
