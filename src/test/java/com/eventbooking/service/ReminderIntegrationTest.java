package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.entity.*;
import com.eventbooking.job.EventReminderJob;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The reminder query and claim against real MySQL (migration V114). */
class ReminderIntegrationTest extends AbstractIntegrationTest {

    @Autowired private EventReminderJob job;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcClient jdbc;

    private final List<Long> events = new ArrayList<>();
    private User user;

    @AfterEach
    void cleanUp() {
        bookingRepository.deleteAll();
        events.forEach(eventRepository::deleteById);
        if (user != null) userRepository.deleteById(user.getId());
    }

    private Event event(LocalDateTime when, ApprovalStatus approval) {
        Event e = eventRepository.save(Event.builder().name("Reminder test").venue("Hall")
                .eventDate(when).totalSeats(10).availableSeats(9).ticketPrice(BigDecimal.ZERO)
                .status(Status.UPCOMING).approvalStatus(approval).build());
        events.add(e.getId());
        return e;
    }

    private Booking booking(Event event, LocalDateTime bookedAt) {
        Booking b = bookingRepository.save(Booking.builder().user(user).event(event).seatsBooked(1)
                .totalAmount(BigDecimal.ZERO).status(BookingStatus.CONFIRMED).build());
        // bookedAt is set on insert; move it back in time for the test.
        jdbc.sql("UPDATE bookings SET booked_at = ? WHERE id = ?").params(bookedAt, b.getId()).update();
        return b;
    }

    private LocalDateTime reminderSentAt(Booking b) {
        return jdbc.sql("SELECT reminder_sent_at FROM bookings WHERE id = ?").param(b.getId())
                .query((rs, row) -> rs.getObject(1, LocalDateTime.class)).list().get(0);
    }

    @Test
    void claimsOnlyBookingsInsideTheWindowAndOnlyOnce() {
        long n = System.nanoTime();
        user = userRepository.save(User.builder().name("Rem").email("rem" + n + "@test.com")
                .phone("5" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(Role.USER).emailVerified(true).build());
        LocalDateTime now = LocalDateTime.now();

        Booking due = booking(event(now.plusHours(20), ApprovalStatus.APPROVED), now.minusDays(3));
        Booking tooFar = booking(event(now.plusDays(3), ApprovalStatus.APPROVED), now.minusDays(3));
        Booking tooSoon = booking(event(now.plusHours(1), ApprovalStatus.APPROVED), now.minusDays(3));
        Booking unapproved = booking(event(now.plusHours(20), ApprovalStatus.PENDING), now.minusDays(3));

        job.sendDueReminders();

        assertThat(reminderSentAt(due)).isNotNull();
        assertThat(reminderSentAt(tooFar)).isNull();
        assertThat(reminderSentAt(tooSoon)).isNull();
        assertThat(reminderSentAt(unapproved)).isNull();

        LocalDateTime first = reminderSentAt(due);
        job.sendDueReminders();
        assertThat(reminderSentAt(due)).isEqualTo(first);
    }
}
