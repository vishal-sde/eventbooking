package com.eventbooking.service;

import com.eventbooking.entity.ProcessedWebhook;
import com.eventbooking.payment.PaymentGateway;
import com.eventbooking.repository.ProcessedWebhookRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentWebhookService {

    private final PaymentGateway gateway;
    private final PaymentService paymentService;
    private final ProcessedWebhookRepository processedWebhookRepository;

    /**
     * Throws PaymentVerificationException for a bad signature (-> 400). Any other exception
     * means processing failed and the provider should retry (-> 500).
     */
    public void handle(byte[] rawBody, Map<String, String> headers) {
        PaymentGateway.WebhookEvent event = gateway.parseWebhook(rawBody, headers);

        // Cheap short-circuit. Correctness does NOT depend on it: settlement is idempotent.
        if (processedWebhookRepository.existsByProviderAndEventId(gateway.name(), event.eventId())) {
            log.info("Duplicate webhook {} ignored", event.eventId());
            return;
        }

        switch (event.type()) {
            case PAYMENT_CAPTURED -> paymentService.handleCaptured(new PaymentGateway.VerifiedPayment(
                    event.paymentId(), event.orderId(), event.amount(), event.currency(), event.fee()));
            case PAYMENT_FAILED -> log.info("Payment attempt failed for order {} (the user may retry)",
                    event.orderId());
            case IGNORED -> log.debug("Webhook {} of an unhandled type ignored", event.eventId());
        }

        // Recorded only after success, so a failure above leaves it unrecorded and the retry runs again.
        try {
            processedWebhookRepository.save(ProcessedWebhook.builder()
                    .provider(gateway.name())
                    .eventId(event.eventId())
                    .eventType(event.type().name())
                    .receivedAt(LocalDateTime.now())
                    .build());
        } catch (DataIntegrityViolationException concurrentDuplicate) {
            log.debug("Webhook {} was recorded by a concurrent delivery", event.eventId());
        }
    }
}