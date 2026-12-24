package com.eventbooking.job;

import com.eventbooking.entity.Booking;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.service.EmailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Emails attendees about a day before their event. Reminders noticeably cut no-shows for free
 * events, where nobody has paid and it is easy to forget.
 *
 * Window: events starting between 3 and 24 hours from now. Bookings made within 12 hours of the
 * event are skipped (they just got a confirmation). Each booking is claimed atomically before
 * its email is queued, so it is reminded once even with several instances running.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EventReminderJob {

    static final int WINDOW_START_HOURS = 3;
    static final int WINDOW_END_HOURS = 24;
    static final int SKIP_IF_BOOKED_WITHIN_HOURS = 12;
    private static final int BATCH = 200;

    private final BookingRepository bookingRepository;
    private final EmailService emailService;

    @Scheduled(fixedDelay = 15 * 60 * 1000, initialDelay = 2 * 60 * 1000)
    @Transactional
    public void sendDueReminders() {
        LocalDateTime now = LocalDateTime.now();
        List<Booking> due = bookingRepository.findDueForReminder(
                now.plusHours(WINDOW_START_HOURS), now.plusHours(WINDOW_END_HOURS), PageRequest.of(0, BATCH));
        int sent = 0;
        for (Booking booking : due) {
            // Claim first, so the booking leaves the queue whether or not it gets an email.
            if (bookingRepository.markReminderSent(booking.getId(), now) != 1) {
                continue;   // another instance got it
            }
            boolean bookedLate = booking.getBookedAt() != null && booking.getBookedAt()
                    .isAfter(booking.getEvent().getEventDate().minusHours(SKIP_IF_BOOKED_WITHIN_HOURS));
            if (!bookedLate) {
                emailService.sendEventReminder(booking);
                sent++;
            }
        }
        if (sent > 0) {
            log.info("Event reminders queued: {}", sent);
        }
    }
}
