package com.eventbooking.dto;

import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class PaymentDto {

    private PaymentDto() {}

    public record OrderResponse(
            Long paymentId,
            String bookingRef,
            boolean paymentRequired,   // false for free events: the booking is already confirmed
            String provider,
            String keyId,
            String orderId,
            BigDecimal amount,
            String currency,
            LocalDateTime expiresAt) {}

    public record VerifyRequest(
            @NotBlank String orderId,
            @NotBlank String paymentId,
            @NotBlank String signature) {}
}