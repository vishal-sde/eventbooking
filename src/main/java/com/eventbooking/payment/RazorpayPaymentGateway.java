package com.eventbooking.payment;

import com.eventbooking.exception.PaymentGatewayException;
import com.eventbooking.exception.PaymentVerificationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Razorpay Orders API, Standard Checkout and webhooks. Active when app.payments.provider=razorpay.
 *
 * <p>Trust rules:
 * <ul>
 *   <li>The browser's checkout callback is only a hint. Its signature is checked, and then the
 *       payment is fetched from Razorpay's API, which is what decides the amount and status.</li>
 *   <li>Webhooks are accepted only with a valid HMAC over the exact raw body.</li>
 *   <li>Amounts go to Razorpay in paise and come back in rupees; nothing is rounded silently.</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.payments.provider", havingValue = "razorpay")
public class RazorpayPaymentGateway implements PaymentGateway {

    static final String DEFAULT_BASE_URL = "https://api.razorpay.com";
    private static final org.springframework.core.ParameterizedTypeReference<Map<String, Object>> JSON_MAP =
            new org.springframework.core.ParameterizedTypeReference<>() {};

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;
    private final ObjectMapper objectMapper;
    private final RestClient http;

    @Autowired
    public RazorpayPaymentGateway(@Value("${app.payments.razorpay.key-id:}") String keyId,
                                  @Value("${app.payments.razorpay.key-secret:}") String keySecret,
                                  @Value("${app.payments.razorpay.webhook-secret:}") String webhookSecret,
                                  @Value("${app.payments.razorpay.base-url:" + DEFAULT_BASE_URL + "}") String baseUrl,
                                  ObjectMapper objectMapper,
                                  RestClient.Builder builder) {
        this(keyId, keySecret, webhookSecret, baseUrl, objectMapper, builder.requestFactory(timeouts()), false);
    }

    /** {@code forTests}: the builder is used as given (e.g. bound to MockRestServiceServer). */
    RazorpayPaymentGateway(String keyId, String keySecret, String webhookSecret, String baseUrl,
                           ObjectMapper objectMapper, RestClient.Builder builder, boolean forTests) {
        this.keyId = require(keyId, "RAZORPAY_KEY_ID");
        this.keySecret = require(keySecret, "RAZORPAY_KEY_SECRET");
        this.webhookSecret = require(webhookSecret, "RAZORPAY_WEBHOOK_SECRET");
        if (!this.keyId.startsWith("rzp_test_") && !this.keyId.startsWith("rzp_live_")) {
            throw new IllegalStateException("RAZORPAY_KEY_ID should start with rzp_test_ or rzp_live_");
        }
        this.objectMapper = objectMapper;
        String basic = Base64.getEncoder().encodeToString(
                (this.keyId + ":" + this.keySecret).getBytes(StandardCharsets.UTF_8));
        this.http = builder
                .baseUrl(baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl)
                .defaultHeader("Authorization", "Basic " + basic)
                .build();
        log.info("Razorpay payments enabled in {} mode", this.keyId.startsWith("rzp_live_") ? "LIVE" : "TEST");
    }

    @Override public String name() { return "razorpay"; }

    @Override public String publicKey() { return keyId; }

    // ── orders ───────────────────────────────────────────────────────────────

    @Override
    public ProviderOrder createOrder(String receipt, BigDecimal amount, String currency) {
        Map<String, Object> body = Map.of(
                "amount", toPaise(amount),
                "currency", currency,
                "receipt", receipt.length() > 40 ? receipt.substring(0, 40) : receipt,
                "notes", Map.of("booking_ref", receipt));
        Map<String, Object> order = call("create order", () -> http.post().uri("/v1/orders")
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JSON_MAP));
        return new ProviderOrder(text(order, "id"));
    }

    // ── browser callback ─────────────────────────────────────────────────────

    @Override
    public VerifiedPayment verifyPayment(String orderId, String paymentId, String signature) {
        // 1. Razorpay signs "order_id|payment_id" with the key secret. Reject forgeries before any API call.
        if (orderId == null || paymentId == null
                || !constantTimeEquals(hmacHex(keySecret, (orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)), signature)) {
            throw new PaymentVerificationException("Invalid payment signature");
        }
        // 2. Ask Razorpay what actually happened; never trust amounts from the browser.
        Map<String, Object> payment = fetchPayment(paymentId);
        if (!orderId.equals(text(payment, "order_id"))) {
            throw new PaymentVerificationException("Payment does not belong to this order");
        }
        String status = text(payment, "status");
        if ("authorized".equals(status)) {
            // Auto-capture is off on this Razorpay account: capture now so the money is actually taken.
            payment = capture(paymentId, paise(payment), text(payment, "currency"));
            status = text(payment, "status");
        }
        if (!"captured".equals(status)) {
            throw new PaymentVerificationException("Payment is not complete (status: " + status + ")");
        }
        return new VerifiedPayment(paymentId, orderId, fromPaise(paise(payment)), text(payment, "currency"), fee(payment));
    }

    // ── refunds ──────────────────────────────────────────────────────────────

    /**
     * Full refunds only. Retrying after an unclear failure cannot pay out twice: Razorpay refuses
     * refunds that would exceed the captured amount.
     */
    @Override
    public String refund(String paymentId, BigDecimal amount, String currency) {
        Map<String, Object> refund = call("refund", () -> http.post().uri("/v1/payments/{id}/refund", paymentId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", toPaise(amount), "speed", "normal"))
                .retrieve().body(JSON_MAP));
        return text(refund, "id");
    }

    // ── reconciliation ───────────────────────────────────────────────────────

    @Override
    public List<ProviderPayment> paymentsForOrder(String orderId) {
        Map<String, Object> result = call("list order payments", () -> http.get().uri("/v1/orders/{id}/payments", orderId)
                .retrieve().body(JSON_MAP));
        List<ProviderPayment> payments = new ArrayList<>();
        if (result.get("items") instanceof List<?> items) {
            for (Object item : items) {
                Map<String, Object> p = asMap(item);
                payments.add(new ProviderPayment(text(p, "id"), orderId, fromPaise(paise(p)),
                        text(p, "currency"), "captured".equals(text(p, "status")), fee(p)));
            }
        }
        return payments;
    }

    // ── webhooks ─────────────────────────────────────────────────────────────

    @Override
    public WebhookEvent parseWebhook(byte[] rawBody, Map<String, String> headers) {
        if (!constantTimeEquals(hmacHex(webhookSecret, rawBody), headers.get("x-razorpay-signature"))) {
            throw new PaymentVerificationException("Invalid webhook signature");
        }
        Map<String, Object> root;
        try {
            root = asMap(objectMapper.readValue(rawBody, Map.class));
        } catch (RuntimeException e) {
            throw new PaymentVerificationException("Malformed webhook body");
        }
        String event = text(root, "event");
        // Razorpay sends a unique id per event in this header; retries of the same event reuse it.
        String eventId = headers.get("x-razorpay-event-id");
        if (eventId == null || eventId.isBlank()) {
            eventId = "sha256:" + HexFormat.of().formatHex(sha256(rawBody));
        }
        Map<String, Object> payment = asMap(asMap(asMap(root.get("payload")).get("payment")).get("entity"));
        WebhookEvent.Type type = switch (String.valueOf(event)) {
            case "payment.captured", "order.paid" -> WebhookEvent.Type.PAYMENT_CAPTURED;
            case "payment.failed" -> WebhookEvent.Type.PAYMENT_FAILED;
            default -> WebhookEvent.Type.IGNORED;
        };
        if (type != WebhookEvent.Type.IGNORED && payment.isEmpty()) {
            throw new PaymentVerificationException("Webhook has no payment entity");
        }
        if (type == WebhookEvent.Type.IGNORED) {
            return new WebhookEvent(eventId, type, null, null, null, null);
        }
        return new WebhookEvent(eventId, type, text(payment, "order_id"), text(payment, "id"),
                fromPaise(paise(payment)), text(payment, "currency"), fee(payment));
    }

    // ── HTTP helpers ─────────────────────────────────────────────────────────

    private Map<String, Object> fetchPayment(String paymentId) {
        return call("fetch payment", () -> http.get().uri("/v1/payments/{id}", paymentId)
                .retrieve().body(JSON_MAP));
    }

    private Map<String, Object> capture(String paymentId, long amountPaise, String currency) {
        return call("capture payment", () -> http.post().uri("/v1/payments/{id}/capture", paymentId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amountPaise, "currency", currency))
                .retrieve().body(JSON_MAP));
    }

    private <T> T call(String action, java.util.function.Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null) throw new PaymentGatewayException("Razorpay " + action + ": empty response");
            return result;
        } catch (RestClientResponseException e) {
            // Keep Razorpay's own error description for the logs; never log the key secret.
            throw new PaymentGatewayException("Razorpay " + action + " failed (HTTP " + e.getStatusCode().value()
                    + "): " + errorDescription(e.getResponseBodyAsString()));
        } catch (RestClientException e) {
            throw new PaymentGatewayException("Razorpay " + action + " failed: " + e.getMessage());
        }
    }

    private String errorDescription(String body) {
        try {
            Map<String, Object> error = asMap(asMap(objectMapper.readValue(body, Map.class)).get("error"));
            String description = text(error, "description");
            return description != null ? description : body;
        } catch (RuntimeException e) {
            return body == null ? "" : body.substring(0, Math.min(body.length(), 200));
        }
    }

    // ── money and crypto helpers ─────────────────────────────────────────────

    static long toPaise(BigDecimal rupees) {
        try {
            return rupees.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Amount has more than 2 decimal places: " + rupees);
        }
    }

    static BigDecimal fromPaise(long paise) {
        return BigDecimal.valueOf(paise).movePointLeft(2);
    }

    static String hmacHex(String secret, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = actual == null ? new byte[0] : actual.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private static String text(Map<String, Object> node, String field) {
        Object value = node.get(field);
        return value == null ? null : value.toString();
    }

    /** Razorpay amounts are integers in paise. */
    private static long paise(Map<String, Object> node) {
        Object value = node.get("amount");
        if (value instanceof Number number) return number.longValue();
        throw new PaymentGatewayException("Razorpay response has no amount");
    }

    /** Razorpay's fee for a captured payment, in paise and including GST; absent before capture. */
    private static BigDecimal fee(Map<String, Object> node) {
        return node.get("fee") instanceof Number number ? fromPaise(number.longValue()) : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static String require(String value, String envName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(envName + " must be set when PAYMENTS_PROVIDER=razorpay");
        }
        return value.trim();
    }

    private static JdkClientHttpRequestFactory timeouts() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(20));
        return factory;
    }
}
