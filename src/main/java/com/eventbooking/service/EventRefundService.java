package com.eventbooking.service;

import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import com.eventbooking.payment.PaymentGateway;
import com.eventbooking.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * When an event is cancelled, every successful payment for it is refunded in full and the
 * organizer's earnings are reversed. Failed refunds are left REFUND_FAILED; the reconciliation
 * job retries them and the admin "issues" list shows them.
 */
@Slf4j
@Service
public class EventRefundService {

    private final PaymentRepository paymentRepository;
    private final PaymentGateway gateway;
    private final SettlementLedger ledger;
    private final TransactionTemplate tx;

    /**
     * Each step gets its OWN transaction (REQUIRES_NEW). This runs from an after-commit hook,
     * where a plain REQUIRED transaction would silently join the already-finished one and its
     * writes would never be committed.
     */
    public EventRefundService(PaymentRepository paymentRepository, PaymentGateway gateway,
                              SettlementLedger ledger, PlatformTransactionManager transactionManager) {
        this.paymentRepository = paymentRepository;
        this.gateway = gateway;
        this.ledger = ledger;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Returns how many refunds went through now. */
    public int refundCancelledEvent(Long eventId) {
        List<Payment> paid = tx.execute(status -> paymentRepository.findSucceededForEvent(eventId));
        int refunded = 0;
        for (Payment payment : paid) {
            LocalDateTime now = LocalDateTime.now();
            // Claim the payment and reverse the ledger together, before any money moves.
            Boolean claimed = tx.execute(status -> {
                if (paymentRepository.transition(payment.getId(), PaymentStatus.SUCCEEDED,
                        PaymentStatus.REFUND_PENDING, "Event cancelled", now) == 0) {
                    return false;
                }
                ledger.recordReversal(payment);
                return true;
            });
            if (!Boolean.TRUE.equals(claimed)) continue;
            try {
                String refundId = gateway.refund(payment.getProviderPaymentId(), payment.getAmount(), payment.getCurrency());
                tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                        PaymentStatus.REFUND_PENDING, PaymentStatus.REFUNDED, "Event cancelled: refund " + refundId, LocalDateTime.now()));
                refunded++;
            } catch (RuntimeException e) {
                log.error("Refund for payment {} of cancelled event {} failed; will retry: {}",
                        payment.getId(), eventId, e.getMessage());
                String reason = e.getMessage() == null ? "Refund failed" : e.getMessage();
                tx.executeWithoutResult(status -> paymentRepository.transition(payment.getId(),
                        PaymentStatus.REFUND_PENDING, PaymentStatus.REFUND_FAILED,
                        reason.length() > 255 ? reason.substring(0, 255) : reason, LocalDateTime.now()));
            }
        }
        if (!paid.isEmpty()) {
            log.info("Cancelled event {}: {} of {} paid bookings refunded", eventId, refunded, paid.size());
        }
        return refunded;
    }
}
