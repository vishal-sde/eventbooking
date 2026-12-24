package com.eventbooking.job;

import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import com.eventbooking.payment.PaymentGateway;
import com.eventbooking.repository.PaymentRepository;
import com.eventbooking.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Catches what the browser callback and the webhook both missed. Every few minutes:
 * <ol>
 *   <li>For each payment order still waiting for money, ask the provider whether it captured a
 *       payment. If so, settle it exactly as a webhook would (confirm the booking, or refund if
 *       the seats were already released). Settlement is idempotent, so racing a late webhook is safe.</li>
 *   <li>Retry refunds that failed earlier.</li>
 * </ol>
 * It never marks anything as failed just because no payment was found: UPI payments can land late,
 * and closing the order early would strand that money.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentReconciliationJob {

    public record Summary(int ordersChecked, int paymentsRecovered, int refundsRetried, int refundsStillFailing, int errors) {}

    private final PaymentGateway gateway;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;

    /** Leave fresh orders to the browser and webhook; they normally settle within seconds. */
    @Value("${app.payments.reconcile.min-age-minutes:10}")
    private int minAgeMinutes;

    /** Razorpay can still capture a few days later (bank delays); after that, stop asking. */
    @Value("${app.payments.reconcile.max-age-hours:72}")
    private int maxAgeHours;

    @Scheduled(fixedDelayString = "${app.payments.reconcile.interval-ms:300000}",
               initialDelayString = "${app.payments.reconcile.initial-delay-ms:120000}")
    public void scheduled() {
        if ("disabled".equals(gateway.name())) {
            return;
        }
        Summary summary = reconcile();
        if (summary.paymentsRecovered() > 0 || summary.refundsRetried() > 0 || summary.errors() > 0) {
            log.info("Payment reconciliation: {}", summary);
        }
    }

    public Summary reconcile() {
        LocalDateTime now = LocalDateTime.now();
        int checked = 0, recovered = 0, retried = 0, stillFailing = 0, errors = 0;

        List<Payment> open = paymentRepository.findOpenOrders(gateway.name(),
                now.minusHours(maxAgeHours), now.minusMinutes(minAgeMinutes), PageRequest.of(0, 100));
        for (Payment payment : open) {
            checked++;
            try {
                var captured = gateway.paymentsForOrder(payment.getProviderOrderId()).stream()
                        .filter(PaymentGateway.ProviderPayment::captured)
                        .findFirst();
                if (captured.isPresent()) {
                    var p = captured.get();
                    log.warn("Reconciliation: order {} was paid ({}) but never settled here; settling now",
                            payment.getProviderOrderId(), p.paymentId());
                    paymentService.handleCaptured(new PaymentGateway.VerifiedPayment(
                            p.paymentId(), payment.getProviderOrderId(), p.amount(), p.currency(), p.fee()));
                    recovered++;
                }
            } catch (RuntimeException e) {
                errors++;
                log.error("Reconciliation of order {} failed: {}", payment.getProviderOrderId(), e.getMessage());
            }
        }

        // A failed refund is retried at most every 30 minutes, so a provider outage isn't hammered.
        for (Payment payment : paymentRepository.findTop50ByProviderAndStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
                gateway.name(), PaymentStatus.REFUND_FAILED, now.minusMinutes(30))) {
            try {
                if (paymentService.retryRefund(payment)) retried++;
                else stillFailing++;
            } catch (RuntimeException e) {
                errors++;
                log.error("Refund retry for payment {} crashed: {}", payment.getId(), e.getMessage());
            }
        }
        return new Summary(checked, recovered, retried, stillFailing, errors);
    }
}
