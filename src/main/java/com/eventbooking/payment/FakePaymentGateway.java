package com.eventbooking.payment;

import com.eventbooking.exception.PaymentGatewayException;
import com.eventbooking.exception.PaymentVerificationException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory stand-in for a real provider. Only active when app.payments.provider=fake. */
@Component
@ConditionalOnProperty(name = "app.payments.provider", havingValue = "fake")
public class FakePaymentGateway implements PaymentGateway {

    private static final String PAYMENT_SECRET = "fake-gateway-secret-NOT-for-production";
    private static final String WEBHOOK_SECRET = "fake-webhook-secret-NOT-for-production";

    private record FakeOrder(BigDecimal amount, String currency) {}

    /** The JSON shape of a fake webhook body. */
    public record FakeWebhookBody(String eventId, String type, String orderId, String paymentId,
                                  BigDecimal amount, String currency) {}

    private final ObjectMapper objectMapper;
    private final Map<String, FakeOrder> orders = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> paidAmountOverrides = new ConcurrentHashMap<>();
    private volatile boolean failNextRefund;
    private final Map<String, java.util.List<ProviderPayment>> providerPayments = new ConcurrentHashMap<>();

    public FakePaymentGateway(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override public String name() { return "fake"; }

    @Override public String publicKey() { return "fake_public_key"; }

    @Override
    public ProviderOrder createOrder(String receipt, BigDecimal amount, String currency) {
        String orderId = "order_fake_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        orders.put(orderId, new FakeOrder(amount, currency));
        return new ProviderOrder(orderId);
    }

    @Override
    public VerifiedPayment verifyPayment(String orderId, String paymentId, String signature) {
        if (!matches(sign(orderId, paymentId), signature)) {
            throw new PaymentVerificationException("Invalid payment signature");
        }
        FakeOrder order = orders.get(orderId);
        if (order == null) {
            throw new PaymentVerificationException("Unknown payment order");
        }
        BigDecimal paid = paidAmountOverrides.getOrDefault(orderId, order.amount());
        return new VerifiedPayment(paymentId, orderId, paid, order.currency(), fakeFee(paid));
    }

    @Override
    public String refund(String paymentId, BigDecimal amount, String currency) {
        if (failNextRefund) {
            failNextRefund = false;
            throw new PaymentGatewayException("Simulated refund failure");
        }
        return "rfnd_fake_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    @Override
    public WebhookEvent parseWebhook(byte[] rawBody, Map<String, String> headers) {
        if (!matches(signWebhook(rawBody), headers.get("x-fake-signature"))) {
            throw new PaymentVerificationException("Invalid webhook signature");
        }
        FakeWebhookBody body;
        try {
            body = objectMapper.readValue(rawBody, FakeWebhookBody.class);
        } catch (RuntimeException e) {
            throw new PaymentVerificationException("Malformed webhook body");
        }
        WebhookEvent.Type type = switch (String.valueOf(body.type())) {
            case "payment.captured" -> WebhookEvent.Type.PAYMENT_CAPTURED;
            case "payment.failed" -> WebhookEvent.Type.PAYMENT_FAILED;
            default -> WebhookEvent.Type.IGNORED;
        };
        return new WebhookEvent(body.eventId(), type, body.orderId(), body.paymentId(),
                body.amount(), body.currency(), body.amount() == null ? null : fakeFee(body.amount()));
    }

    @Override
    public java.util.List<ProviderPayment> paymentsForOrder(String orderId) {
        return java.util.List.copyOf(providerPayments.getOrDefault(orderId, java.util.List.of()));
    }

    // ── helpers for tests and the dev endpoints ──────────────────────────────

    /** The provider captured money for this order but neither the browser nor a webhook told us. */
    public String simulateSilentCapture(String orderId) {
        FakeOrder order = orders.get(orderId);
        if (order == null) throw new IllegalArgumentException("Unknown order " + orderId);
        String paymentId = "pay_fake_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        providerPayments.computeIfAbsent(orderId, id -> new java.util.concurrent.CopyOnWriteArrayList<>())
                .add(0, new ProviderPayment(paymentId, orderId, order.amount(), order.currency(), true, fakeFee(order.amount())));
        return paymentId;
    }

    public static String sign(String orderId, String paymentId) {
        return hmacHex(PAYMENT_SECRET, (orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8));
    }

    public static String signWebhook(byte[] rawBody) {
        return hmacHex(WEBHOOK_SECRET, rawBody);
    }

    /** Make the provider report a different paid amount for this order (to test mismatches). */
    public void simulatePaidAmount(String orderId, BigDecimal amount) {
        paidAmountOverrides.put(orderId, amount);
    }

    public void failNextRefund() { this.failNextRefund = true; }

    /** Like Razorpay's standard pricing: 2% plus 18% GST on that fee = 2.36%, in paise. */
    public static BigDecimal fakeFee(BigDecimal amount) {
        return amount.multiply(new BigDecimal("0.0236")).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static boolean matches(String expected, String actual) {
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = actual == null ? new byte[0] : actual.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);   // constant-time comparison
    }

    private static String hmacHex(String secret, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}