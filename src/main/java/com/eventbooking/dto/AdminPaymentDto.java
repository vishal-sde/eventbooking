package com.eventbooking.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class AdminPaymentDto {

    private AdminPaymentDto() {}

    /** A payment someone has to look at: money that may need to go back to an attendee. */
    public record Issue(Long paymentId, String bookingRef, String eventName, String attendeeEmail,
                        String status, BigDecimal amount, String currency, String providerPaymentId,
                        String providerOrderId, String reason, LocalDateTime updatedAt) {}
}
