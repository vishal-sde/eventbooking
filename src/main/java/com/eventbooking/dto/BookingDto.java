package com.eventbooking.dto;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class BookingDto {
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateRequest {

        @NotNull(message = "User id is required")
        private Long userId;

        @NotNull(message = "Event id is required")
        private Long eventId;

        @NotNull(message = "Number of seats is required")
        @Min(value = 1,message = "Must book at least 1 ticket")
        @Max(value = 10,message = "Cannot book more than 10 seats at once")
        private Integer seatsRequired;

        /** Answers to the event's registration questions, keyed by question id. */
        @jakarta.validation.constraints.Size(max = 20)
        private java.util.Map<String, Object> answers;

        /** For a fest with sub-events: the ones to register for (at least one). */
        @jakarta.validation.constraints.Size(max = 20, message = "Choose at most 20 sub-events")
        private java.util.List<Long> subEventIds;

    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Response {
        private Long id;
        private String bookingRef;
        private Long userId;
        private String userName;
        private Long eventId;
        private String eventName;
        private LocalDateTime eventDate;
        private String eventVenue;
        private Integer seatsBooked;
        private BigDecimal totalAmount;
        private BookingStatus status;
        private LocalDateTime bookedAt;
        private LocalDateTime cancelledAt;
        private LocalDateTime expiresAt;
        private LocalDateTime checkedInAt;
        /** Chosen sub-events, e.g. "Quiz, Paper presentation"; null if the event has none. */
        private String subEvents;
        /** A participation certificate can be downloaded (GET /api/bookings/{ref}/certificates). */
        private boolean certificateAvailable;

        public static Response from(Booking booking){
            Long userId = null;
            String userName = null;
            Long eventId = null;
            String eventName = null;

            try {
                userId = booking.getUser().getId();
                userName = booking.getUser().getName();
            } catch (Exception ignored) {}

            try {
                eventId = booking.getEvent().getId();
                eventName = booking.getEvent().getName();
            } catch (Exception ignored) {}

            return Response.builder()
                    .id(booking.getId())
                    .bookingRef(booking.getBookingRef())
                    .subEvents(booking.getSessionNames())
                    .userId(booking.getUser().getId())
                    .userName(booking.getUser().getName())
                    .eventId(booking.getEvent().getId())
                    .eventName(booking.getEvent().getName())
                    .eventDate(booking.getEvent().getEventDate())
                    .eventVenue(booking.getEvent().getVenue())
                    .seatsBooked(booking.getSeatsBooked())
                    .totalAmount(booking.getTotalAmount())
                    .status(booking.getStatus())
                    .bookedAt(booking.getBookedAt())
                    .cancelledAt(booking.getCancelledAt())
                    .expiresAt(booking.getExpiresAt())
                    .checkedInAt(booking.getCheckedInAt())
                    .certificateAvailable(com.eventbooking.service.CertificateRules.participation(booking, LocalDateTime.now()))
                    .build();
        }
    }
}
