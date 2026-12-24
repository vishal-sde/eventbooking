package com.eventbooking.dto;

import com.eventbooking.entity.EventSession;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** A fest's sub-events (competitions, workshops, sessions). */
public class SubEventDto {

    /** On update, {@code id} identifies an existing sub-event; leave it out to add a new one. */
    public record Request(
            Long id,
            @NotBlank(message = "Every sub-event needs a name")
            @Size(max = 120, message = "Sub-event names can be at most 120 characters") String name,
            @Size(max = 500, message = "Sub-event descriptions can be at most 500 characters") String description,
            @NotNull(message = "Every sub-event needs a price (0 for free)")
            @DecimalMin(value = "0.00", message = "Price cannot be negative")
            @Digits(integer = 10, fraction = 2, message = "Price must have at most 2 decimal places") BigDecimal price,
            @NotNull(message = "Every sub-event needs a seat limit")
            @Min(value = 1, message = "A sub-event needs at least 1 seat")
            @Max(value = 10000, message = "A sub-event can have at most 10000 seats") Integer totalSeats,
            LocalDateTime startsAt) {}

    public record Response(Long id, String name, String description, BigDecimal price, int totalSeats,
                           int availableSeats, LocalDateTime startsAt) {
        public static Response from(EventSession s) {
            return new Response(s.getId(), s.getName(), s.getDescription(), s.getPrice(), s.getTotalSeats(),
                    s.getAvailableSeats(), s.getStartsAt());
        }
    }
}
