package com.eventbooking.payment;

import com.eventbooking.exception.PaymentGatewayException;
import com.eventbooking.exception.PaymentVerificationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The Razorpay connector against a mock HTTP server: no network, no real keys. */
class RazorpayPaymentGatewayTest {

    private static final String KEY_ID = "rzp_test_abc123";
    private static final String KEY_SECRET = "test_key_secret";
    private static final String WEBHOOK_SECRET = "test_webhook_secret";
    private static final String API = "https://api.razorpay.com";

    private MockRestServiceServer server;
    private RazorpayPaymentGateway gateway;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        gateway = new RazorpayPaymentGateway(KEY_ID, KEY_SECRET, WEBHOOK_SECRET, API,
                JsonMapper.builder().build(), builder, true);
    }

    @Test
    @DisplayName("creates an order in paise with basic auth")
    void createOrderSendsPaise() {
        String basic = Base64.getEncoder().encodeToString((KEY_ID + ":" + KEY_SECRET).getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo(API + "/v1/orders"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic " + basic))
                .andExpect(jsonPath("$.amount").value(49950))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.receipt").value("BK-1234ABCD"))
                .andRespond(withSuccess("{\"id\":\"order_N1\",\"amount\":49950,\"status\":\"created\"}", MediaType.APPLICATION_JSON));

        PaymentGateway.ProviderOrder order = gateway.createOrder("BK-1234ABCD", new BigDecimal("499.50"), "INR");

        assertThat(order.orderId()).isEqualTo("order_N1");
        server.verify();
    }

    @Test
    @DisplayName("a forged checkout signature is rejected before Razorpay is even called")
    void forgedSignatureRejected() {
        assertThatThrownBy(() -> gateway.verifyPayment("order_N1", "pay_P1", "deadbeef"))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("signature");
        server.verify();   // no requests were made
    }

    @Test
    @DisplayName("a valid signature is double-checked against Razorpay's own record of the payment")
    void verifiedPaymentUsesRazorpaysAmount() {
        server.expect(requestTo(API + "/v1/payments/pay_P1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(payment("pay_P1", "order_N1", "captured", 49950), MediaType.APPLICATION_JSON));

        PaymentGateway.VerifiedPayment verified =
                gateway.verifyPayment("order_N1", "pay_P1", checkoutSignature("order_N1", "pay_P1"));

        assertThat(verified.amount()).isEqualByComparingTo("499.50");
        assertThat(verified.currency()).isEqualTo("INR");
        assertThat(verified.paymentId()).isEqualTo("pay_P1");
        server.verify();
    }

    @Test
    @DisplayName("an authorized-only payment is captured so the money is actually taken")
    void authorizedPaymentIsCaptured() {
        server.expect(requestTo(API + "/v1/payments/pay_P1"))
                .andRespond(withSuccess(payment("pay_P1", "order_N1", "authorized", 49950), MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/v1/payments/pay_P1/capture"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.amount").value(49950))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andRespond(withSuccess(payment("pay_P1", "order_N1", "captured", 49950), MediaType.APPLICATION_JSON));

        PaymentGateway.VerifiedPayment verified =
                gateway.verifyPayment("order_N1", "pay_P1", checkoutSignature("order_N1", "pay_P1"));

        assertThat(verified.amount()).isEqualByComparingTo("499.50");
        server.verify();
    }

    @Test
    @DisplayName("a payment that belongs to a different order is refused")
    void paymentForAnotherOrderRefused() {
        server.expect(requestTo(API + "/v1/payments/pay_P1"))
                .andRespond(withSuccess(payment("pay_P1", "order_OTHER", "captured", 100), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> gateway.verifyPayment("order_N1", "pay_P1", checkoutSignature("order_N1", "pay_P1")))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("order");
    }

    @Test
    @DisplayName("a failed payment is not treated as paid")
    void failedPaymentRefused() {
        server.expect(requestTo(API + "/v1/payments/pay_P1"))
                .andRespond(withSuccess(payment("pay_P1", "order_N1", "failed", 49950), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> gateway.verifyPayment("order_N1", "pay_P1", checkoutSignature("order_N1", "pay_P1")))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("failed");
    }

    @Test
    @DisplayName("refunds the full amount in paise")
    void refundSendsPaise() {
        server.expect(requestTo(API + "/v1/payments/pay_P1/refund"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.amount").value(49950))
                .andRespond(withSuccess("{\"id\":\"rfnd_R1\",\"status\":\"processed\"}", MediaType.APPLICATION_JSON));

        assertThat(gateway.refund("pay_P1", new BigDecimal("499.50"), "INR")).isEqualTo("rfnd_R1");
        server.verify();
    }

    @Test
    @DisplayName("Razorpay errors surface as gateway errors with Razorpay's description")
    void apiErrorBecomesGatewayException() {
        server.expect(requestTo(API + "/v1/orders"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"Order amount less than minimum amount allowed\"}}"));

        assertThatThrownBy(() -> gateway.createOrder("BK-1", new BigDecimal("0.50"), "INR"))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("less than minimum");
    }

    @Test
    @DisplayName("lists an order's payments for reconciliation")
    void paymentsForOrder() {
        server.expect(requestTo(API + "/v1/orders/order_N1/payments"))
                .andRespond(withSuccess("{\"entity\":\"collection\",\"count\":2,\"items\":["
                        + payment("pay_A", "order_N1", "failed", 49950) + ","
                        + payment("pay_B", "order_N1", "captured", 49950) + "]}", MediaType.APPLICATION_JSON));

        List<PaymentGateway.ProviderPayment> payments = gateway.paymentsForOrder("order_N1");

        assertThat(payments).hasSize(2);
        assertThat(payments).filteredOn(PaymentGateway.ProviderPayment::captured)
                .singleElement().satisfies(p -> {
                    assertThat(p.paymentId()).isEqualTo("pay_B");
                    assertThat(p.amount()).isEqualByComparingTo("499.50");
                });
    }

    @Test
    @DisplayName("a correctly signed payment.captured webhook is parsed in rupees")
    void capturedWebhookParsed() {
        byte[] body = webhook("payment.captured", "pay_P1", "order_N1", 49950);

        PaymentGateway.WebhookEvent event = gateway.parseWebhook(body, Map.of(
                "x-razorpay-signature", hmac(WEBHOOK_SECRET, body),
                "x-razorpay-event-id", "evt_E1"));

        assertThat(event.type()).isEqualTo(PaymentGateway.WebhookEvent.Type.PAYMENT_CAPTURED);
        assertThat(event.eventId()).isEqualTo("evt_E1");
        assertThat(event.orderId()).isEqualTo("order_N1");
        assertThat(event.paymentId()).isEqualTo("pay_P1");
        assertThat(event.amount()).isEqualByComparingTo("499.50");
    }

    @Test
    @DisplayName("a webhook signed with the wrong secret, or edited after signing, is rejected")
    void tamperedWebhookRejected() {
        byte[] body = webhook("payment.captured", "pay_P1", "order_N1", 49950);
        byte[] edited = webhook("payment.captured", "pay_P1", "order_N1", 100);

        assertThatThrownBy(() -> gateway.parseWebhook(body, Map.of("x-razorpay-signature", hmac("wrong", body))))
                .isInstanceOf(PaymentVerificationException.class);
        assertThatThrownBy(() -> gateway.parseWebhook(edited, Map.of("x-razorpay-signature", hmac(WEBHOOK_SECRET, body))))
                .isInstanceOf(PaymentVerificationException.class);
        assertThatThrownBy(() -> gateway.parseWebhook(body, Map.of()))
                .isInstanceOf(PaymentVerificationException.class);
    }

    @Test
    @DisplayName("other webhook events are acknowledged but ignored")
    void otherEventsIgnored() {
        byte[] body = "{\"event\":\"refund.processed\",\"payload\":{}}".getBytes(StandardCharsets.UTF_8);

        PaymentGateway.WebhookEvent event = gateway.parseWebhook(body, Map.of("x-razorpay-signature", hmac(WEBHOOK_SECRET, body)));

        assertThat(event.type()).isEqualTo(PaymentGateway.WebhookEvent.Type.IGNORED);
        assertThat(event.eventId()).startsWith("sha256:");
    }

    @Test
    @DisplayName("refuses to start with missing secrets or a malformed key")
    void startupChecks() {
        var mapper = JsonMapper.builder().build();
        assertThatThrownBy(() -> new RazorpayPaymentGateway("", KEY_SECRET, WEBHOOK_SECRET, API, mapper, RestClient.builder(), true))
                .hasMessageContaining("RAZORPAY_KEY_ID");
        assertThatThrownBy(() -> new RazorpayPaymentGateway(KEY_ID, KEY_SECRET, " ", API, mapper, RestClient.builder(), true))
                .hasMessageContaining("RAZORPAY_WEBHOOK_SECRET");
        assertThatThrownBy(() -> new RazorpayPaymentGateway("key_abc", KEY_SECRET, WEBHOOK_SECRET, API, mapper, RestClient.builder(), true))
                .hasMessageContaining("rzp_test_");
    }

    @Test
    @DisplayName("rupee amounts convert to paise exactly, never rounded")
    void paiseConversion() {
        assertThat(RazorpayPaymentGateway.toPaise(new BigDecimal("1499"))).isEqualTo(149900);
        assertThat(RazorpayPaymentGateway.toPaise(new BigDecimal("0.10"))).isEqualTo(10);
        assertThat(RazorpayPaymentGateway.fromPaise(149950)).isEqualByComparingTo("1499.50");
        assertThatThrownBy(() -> RazorpayPaymentGateway.toPaise(new BigDecimal("10.005")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String checkoutSignature(String orderId, String paymentId) {
        return hmac(KEY_SECRET, (orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8));
    }

    private static String hmac(String secret, byte[] body) {
        return RazorpayPaymentGateway.hmacHex(secret, body);
    }

    private static String payment(String id, String orderId, String status, long paise) {
        return "{\"id\":\"" + id + "\",\"entity\":\"payment\",\"order_id\":\"" + orderId + "\",\"status\":\"" + status
                + "\",\"amount\":" + paise + ",\"currency\":\"INR\",\"method\":\"upi\"}";
    }

    private static byte[] webhook(String event, String paymentId, String orderId, long paise) {
        return ("{\"entity\":\"event\",\"event\":\"" + event + "\",\"payload\":{\"payment\":{\"entity\":"
                + payment(paymentId, orderId, "captured", paise) + "}}}").getBytes(StandardCharsets.UTF_8);
    }
}
