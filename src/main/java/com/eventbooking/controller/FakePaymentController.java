package com.eventbooking.controller;

import com.eventbooking.payment.FakePaymentGateway;
import com.eventbooking.service.PaymentWebhookService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/** Pretends to be the provider. Exists ONLY when app.payments.provider=fake. */
@RestController
@RequestMapping("/api/dev/payments")
@ConditionalOnProperty(name = "app.payments.provider", havingValue = "fake")
@RequiredArgsConstructor
public class FakePaymentController {

    private final PaymentWebhookService webhookService;

    public record SimulateRequest(@NotBlank String orderId) {}
    public record SimulateResponse(String orderId, String paymentId, String signature) {}
    public record WebhookRequest(@NotBlank String orderId, @NotBlank String amount) {}

    /** Like the checkout popup: returns a paymentId and a valid signature for the order. */
    @PostMapping("/simulate")
    public SimulateResponse simulate(@Valid @RequestBody SimulateRequest request) {
        String paymentId = "pay_fake_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        return new SimulateResponse(request.orderId(), paymentId,
                FakePaymentGateway.sign(request.orderId(), paymentId));
    }

    /** Like the provider calling us after a successful payment, even if the user closed the tab. */
    @PostMapping("/simulate-webhook")
    public ResponseEntity<Void> simulateWebhook(@Valid @RequestBody WebhookRequest request) {
        String body = String.format(
                "{\"eventId\":\"evt_%s\",\"type\":\"payment.captured\",\"orderId\":\"%s\","
                        + "\"paymentId\":\"pay_fake_%s\",\"amount\":%s,\"currency\":\"INR\"}",
                UUID.randomUUID(), request.orderId(),
                UUID.randomUUID().toString().replace("-", "").substring(0, 14),
                new BigDecimal(request.amount()).toPlainString());
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        webhookService.handle(raw, Map.of("x-fake-signature", FakePaymentGateway.signWebhook(raw)));
        return ResponseEntity.ok().build();
    }
}