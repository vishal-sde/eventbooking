package com.eventbooking.job;

import com.eventbooking.entity.*;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.service.EmailService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventReminderJobTest {

    @Mock private BookingRepository bookingRepository;
    @Mock private EmailService emailService;
    @InjectMocks private EventReminderJob job;

    private static Booking booking(long id, LocalDateTime eventDate, LocalDateTime bookedAt) {
        Event event = Event.builder().id(1L).name("Fest").venue("Hall").eventDate(eventDate)
                .ticketPrice(BigDecimal.ZERO).status(Status.UPCOMING).build();
        User user = User.builder().id(id).name("U" + id).email("u" + id + "@example.com").build();
        return Booking.builder().id(id).bookingRef("BK-" + id).user(user).event(event).seatsBooked(1)
                .totalAmount(BigDecimal.ZERO).status(BookingStatus.CONFIRMED).bookedAt(bookedAt).build();
    }

    @Test
    void remindsClaimedBookingsOnce() {
        LocalDateTime eventDate = LocalDateTime.now().plusHours(20);
        Booking early = booking(1, eventDate, eventDate.minusDays(5));
        Booking otherInstanceGotIt = booking(2, eventDate, eventDate.minusDays(5));
        when(bookingRepository.findDueForReminder(any(), any(), any())).thenReturn(List.of(early, otherInstanceGotIt));
        when(bookingRepository.markReminderSent(eq(1L), any())).thenReturn(1);
        when(bookingRepository.markReminderSent(eq(2L), any())).thenReturn(0);

        job.sendDueReminders();

        verify(emailService).sendEventReminder(early);
        verify(emailService, never()).sendEventReminder(otherInstanceGotIt);
    }

    @Test
    void lateBookingsAreMarkedButNotEmailed() {
        LocalDateTime eventDate = LocalDateTime.now().plusHours(6);
        Booking late = booking(3, eventDate, eventDate.minusHours(2));
        when(bookingRepository.findDueForReminder(any(), any(), any())).thenReturn(List.of(late));
        when(bookingRepository.markReminderSent(eq(3L), any())).thenReturn(1);

        job.sendDueReminders();

        verify(bookingRepository).markReminderSent(eq(3L), any());
        verify(emailService, never()).sendEventReminder(any());
    }
}
