package com.eventbooking.service;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.EarningType;
import com.eventbooking.entity.OrganizerEarning;
import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PayoutStatus;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.OrganizerEarningRepository;
import com.eventbooking.repository.PayoutRepository;
import com.eventbooking.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * Writes the organizer ledger. Always called inside the transaction that changes the payment,
 * so a ledger line exists exactly when the money state it describes exists.
 *
 * <p>Rules:
 * <ul>
 *   <li>SALE: gross = ticket total, minus the gateway's actual fee, minus the platform commission.</li>
 *   <li>REVERSAL (refund): gross and commission are given back; the gateway fee is not, because
 *       Razorpay keeps it. So a refunded sale costs the organizer exactly that fee.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementLedger {

    private final OrganizerEarningRepository earningRepository;
    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final PayoutRepository payoutRepository;

    /** Platform commission on paid tickets, in basis points: 200 = 2%. */
    @Value("${app.settlements.commission-bps:200}")
    private int defaultCommissionBps;

    /** Days after an event before its money can be paid out. */
    @Value("${app.settlements.hold-days:2}")
    private int holdDays;

    /** Longer hold until an organizer has received a first payout: limits the damage of a fake event. */
    @Value("${app.settlements.new-organizer-hold-days:7}")
    private int newOrganizerHoldDays;

    public void recordSale(Payment payment, BigDecimal gatewayFee) {
        if (earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.SALE).isPresent()) {
            return;
        }
        Booking booking = bookingRepository.findById(payment.getBookingId()).orElseThrow();
        Long organizerId = booking.getEvent().getOrganizerId();
        if (organizerId == null) {
            log.warn("Payment {} is for event {} which has no organizer: no ledger entry",
                    payment.getId(), booking.getEvent().getId());
            return;
        }
        if (gatewayFee == null) {
            log.warn("Payment {}: gateway fee unknown, recorded as 0", payment.getId());
        }
        int bps = commissionBpsFor(organizerId);
        BigDecimal gross = payment.getAmount();
        BigDecimal fee = gatewayFee == null ? BigDecimal.ZERO.setScale(2) : gatewayFee.setScale(2, RoundingMode.HALF_UP);
        BigDecimal commission = commission(gross, bps);
        earningRepository.save(OrganizerEarning.builder()
                .organizerId(organizerId)
                .eventId(booking.getEvent().getId())
                .bookingId(booking.getId())
                .paymentId(payment.getId())
                .type(EarningType.SALE)
                .gross(gross)
                .gatewayFee(fee)
                .commission(commission)
                .commissionBps(bps)
                .net(gross.subtract(fee).subtract(commission))
                .currency(payment.getCurrency())
                .createdAt(LocalDateTime.now())
                // Fixed now: moving the event earlier later on must not release this money sooner.
                .payableAfter(booking.getEvent().getEventDate().plusDays(holdDaysFor(organizerId)))
                .build());
    }

    /** Hold for this organizer: the longer one until their first payout has been paid. */
    public int holdDaysFor(Long organizerId) {
        return payoutRepository.existsByOrganizerIdAndStatus(organizerId, PayoutStatus.PAID)
                ? holdDays : Math.max(holdDays, newOrganizerHoldDays);
    }

    /** Undoes a SALE when its payment is refunded. No SALE (e.g. never confirmed): nothing to undo. */
    public void recordReversal(Payment payment) {
        OrganizerEarning sale = earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.SALE).orElse(null);
        if (sale == null || earningRepository.findByPaymentIdAndType(payment.getId(), EarningType.REVERSAL).isPresent()) {
            return;
        }
        BigDecimal gross = sale.getGross().negate();
        BigDecimal commission = sale.getCommission().negate();
        BigDecimal fee = BigDecimal.ZERO.setScale(2);
        earningRepository.save(OrganizerEarning.builder()
                .organizerId(sale.getOrganizerId())
                .eventId(sale.getEventId())
                .bookingId(sale.getBookingId())
                .paymentId(sale.getPaymentId())
                .type(EarningType.REVERSAL)
                .gross(gross)
                .gatewayFee(fee)
                .commission(commission)
                .commissionBps(sale.getCommissionBps())
                .net(gross.subtract(fee).subtract(commission))
                .currency(sale.getCurrency())
                .createdAt(LocalDateTime.now())
                // A reversal counts against the balance at once, so nobody is paid for a refunded sale.
                .payableAfter(LocalDateTime.now())
                .build());
    }

    public int commissionBpsFor(Long organizerId) {
        return userRepository.findById(organizerId)
                .map(u -> u.getCommissionBps() != null ? u.getCommissionBps() : defaultCommissionBps)
                .orElse(defaultCommissionBps);
    }

    public int defaultCommissionBps() {
        return defaultCommissionBps;
    }

    static BigDecimal commission(BigDecimal gross, int bps) {
        return gross.multiply(BigDecimal.valueOf(bps)).divide(BigDecimal.valueOf(10_000), 2, RoundingMode.HALF_UP);
    }
}
