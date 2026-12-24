package com.eventbooking.payment;

import com.eventbooking.exception.PaymentGatewayException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.payments.provider", havingValue = "disabled")
public class DisabledPaymentGateway implements PaymentGateway {

    public WebhookEvent parseWebhook(byte[] rawBody, Map<String,String> headers){throw off();}
    private static PaymentGatewayException off() {
        return new PaymentGatewayException("No payment provider is configured");
    }

    @Override public String name() { return "disabled"; }
    @Override public String publicKey() { return ""; }
    @Override public ProviderOrder createOrder(String receipt, BigDecimal amount, String currency) { throw off(); }
    @Override public VerifiedPayment verifyPayment(String orderId, String paymentId, String signature) { throw off(); }
    @Override public String refund(String paymentId, BigDecimal amount, String currency) { throw off(); }
    @Override public java.util.List<ProviderPayment> paymentsForOrder(String orderId) { throw off(); }
}