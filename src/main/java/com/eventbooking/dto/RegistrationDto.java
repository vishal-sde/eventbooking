package com.eventbooking.dto;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.service.RegistrationForms;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** The organizer's view of who registered, for events that shortlist (and any other event). */
public class RegistrationDto {

    public record Registration(String bookingRef, String name, String email, String phone, int seats,
                               BookingStatus status, LocalDateTime registeredAt, Map<String, Object> answers,
                               String subEvents) {
        public static Registration from(Booking b) {
            return new Registration(b.getBookingRef(), b.getUser().getName(), b.getUser().getEmail(),
                    b.getUser().getPhone(), b.getSeatsBooked(), b.getStatus(), b.getBookedAt(),
                    RegistrationForms.parseAnswers(b.getAnswers()), b.getSessionNames());
        }
    }

    public record Overview(Long eventId, String eventName, boolean requiresApproval, int availableSeats,
                           int waiting, int approved, int declined,
                           List<RegistrationQuestion> questions, List<Registration> registrations) {}

    public enum Decision { APPROVE, DECLINE }

    public record DecisionRequest(@NotNull Decision decision,
                                  @NotEmpty @Size(max = 200, message = "Decide at most 200 registrations at a time")
                                  List<@NotNull String> bookingRefs) {}

    public record Skipped(String bookingRef, String reason) {}

    public record DecisionResult(int approved, int declined, List<Skipped> skipped, int availableSeats) {}
}
