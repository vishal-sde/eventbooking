package com.eventbooking.dto;

import com.eventbooking.entity.Booking;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public class CheckInDto {

    /** Exactly one of the two: the scanned QR token, or a booking reference typed by hand. */
    public record Request(@Size(max = 200) String token, @Size(max = 64) String bookingRef) {}

    public enum Outcome {
        /** Let them in. */
        ADMITTED,
        /** Genuine ticket, but it has been used already (shared screenshot, second scan). */
        ALREADY_CHECKED_IN,
        /** Genuine ticket for a different event. */
        WRONG_EVENT,
        /** Genuine ticket that is not valid for entry: cancelled, unpaid, refunded. */
        NOT_VALID,
        /** Not one of our tickets, or the reference does not exist. */
        INVALID
    }

    public record Result(Outcome outcome, String message, String bookingRef, String attendeeName,
                         Integer seats, LocalDateTime checkedInAt) {

        public static Result of(Outcome outcome, String message) {
            return new Result(outcome, message, null, null, null, null);
        }

        public static Result of(Outcome outcome, String message, Booking booking) {
            return new Result(outcome, message, booking.getBookingRef(), booking.getUser().getName(),
                    booking.getSeatsBooked(), booking.getCheckedInAt());
        }
    }

    public record Attendee(String bookingRef, String name, String email, String phone, int seats,
                           LocalDateTime bookedAt, LocalDateTime checkedInAt, java.util.Map<String, Object> answers,
                           String subEvents) {
        public static Attendee from(Booking booking) {
            return new Attendee(booking.getBookingRef(), booking.getUser().getName(), booking.getUser().getEmail(),
                    booking.getUser().getPhone(), booking.getSeatsBooked(), booking.getBookedAt(),
                    booking.getCheckedInAt(), com.eventbooking.service.RegistrationForms.parseAnswers(booking.getAnswers()),
                    booking.getSessionNames());
        }
    }

    public record AttendeeList(Long eventId, String eventName, int bookings, int seats,
                               int checkedInBookings, int checkedInSeats,
                               List<RegistrationQuestion> questions, List<Attendee> attendees) {}

    public record Ticket(String bookingRef, String token) {}
}
