package com.eventbooking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public class DoorDto {

    public record CreateRequest(@NotBlank(message = "Give the link a name, e.g. Gate 2 - Rahul")
                                @Size(max = 60) String label) {}

    /** Returned once, when the link is created: the secret is not stored and can't be shown again. */
    public record Created(Long id, String label, String token, LocalDateTime createdAt) {}

    public record Link(Long id, String label, LocalDateTime createdAt, boolean active) {}

    /** What a volunteer's scanner needs: no attendee details, just the event and the headcount. */
    public record Session(Long eventId, String eventName, String venue, LocalDateTime eventDate,
                          String label, int seats, int checkedInSeats) {}
}
