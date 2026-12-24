package com.eventbooking.payment;

import java.math.BigDecimal;
import java.util.Map;

public interface PaymentGateway {

    String name();

    /** Public key the browser needs to open the provider's checkout. Safe to expose. */
    String publicKey();

    ProviderOrder createOrder(String receipt, BigDecimal amount, String currency);

    /**
     * Checks the provider's signature for (orderId, paymentId) and returns what the provider says
     * was paid. Throws PaymentVerificationException if the signature is not valid.
     */
    VerifiedPayment verifyPayment(String orderId, String paymentId, String signature);

    /** Refunds a captured payment. Returns the provider's refund id. */
    String refund(String paymentId, BigDecimal amount, String currency);

    /**
     * Validates a webhook against the RAW request body and returns a provider-neutral event.
     * Header names in {@code headers} are lower-case. Throws PaymentVerificationException
     * if the signature is missing or wrong. Amounts are returned in MAJOR units (rupees).
     */
    WebhookEvent parseWebhook(byte[] rawBody, Map<String, String> headers);

    /**
     * Every payment the provider knows for this order, newest first. Used by reconciliation to
     * catch payments whose webhook and browser callback were both lost. Amounts in MAJOR units.
     */
    java.util.List<ProviderPayment> paymentsForOrder(String orderId);

    record ProviderOrder(String orderId) {}

    /** {@code fee}: the provider's fee including tax, in MAJOR units; null when not known. */
    record ProviderPayment(String paymentId, String orderId, BigDecimal amount, String currency, boolean captured,
                           BigDecimal fee) {
        public ProviderPayment(String paymentId, String orderId, BigDecimal amount, String currency, boolean captured) {
            this(paymentId, orderId, amount, currency, captured, null);
        }
    }

    /** {@code fee}: the provider's fee including tax, in MAJOR units; null when not known. */
    record VerifiedPayment(String paymentId, String orderId, BigDecimal amount, String currency, BigDecimal fee) {
        public VerifiedPayment(String paymentId, String orderId, BigDecimal amount, String currency) {
            this(paymentId, orderId, amount, currency, null);
        }
    }

    record WebhookEvent(String eventId, Type type, String orderId, String paymentId,
                        BigDecimal amount, String currency, BigDecimal fee) {
        public WebhookEvent(String eventId, Type type, String orderId, String paymentId,
                            BigDecimal amount, String currency) {
            this(eventId, type, orderId, paymentId, amount, currency, null);
        }
        public enum Type { PAYMENT_CAPTURED, PAYMENT_FAILED, IGNORED }
    }
}