package com.eventbooking.service;

import com.eventbooking.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EmailServiceContentTest {

    private EmailProvider provider;
    private EmailService emailService;
    private Booking booking;

    @BeforeEach
    void setUp() {
        provider = mock(EmailProvider.class);
        emailService = new EmailService(provider);
        ReflectionTestUtils.setField(emailService, "mailEnabled", true);
        ReflectionTestUtils.setField(emailService, "publicBaseUrl", "https://evently.in/");
        Event event = Event.builder().id(1L).name("Tech <Fest>").venue("Hall").city("Pune")
                .eventDate(LocalDateTime.of(2027, 2, 14, 18, 30)).ticketPrice(BigDecimal.ZERO).build();
        User user = User.builder().id(2L).name("Asha").email("asha@example.com").build();
        booking = Booking.builder().bookingRef("BK-1A2B3C4D").user(user).event(event).seatsBooked(2)
                .totalAmount(BigDecimal.ZERO).status(BookingStatus.CONFIRMED).build();
    }

    private String sentBody(String subjectStart) {
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(provider).send(eq("asha@example.com"), subject.capture(), body.capture());
        assertThat(subject.getValue()).startsWith(subjectStart);
        return body.getValue();
    }

    @Test
    void freeConfirmationSaysFreeAndLinksToTheTicket() {
        emailService.sendBookingConfirmation(booking);

        String body = sentBody("Booking confirmed");
        assertThat(body).contains("Free").doesNotContain("₹0.00");
        assertThat(body).contains("href=\"https://evently.in/#dashboard\"");
        assertThat(body).contains("Tech &lt;Fest&gt;");
    }

    @Test
    void paidConfirmationShowsTheAmount() {
        booking.setTotalAmount(new BigDecimal("598.00"));

        emailService.sendBookingConfirmation(booking);

        assertThat(sentBody("Booking confirmed")).contains("Amount paid").contains("₹598.00");
    }

    @Test
    void reminderHasTheEssentials() {
        emailService.sendEventReminder(booking);

        String body = sentBody("Coming up: Tech <Fest>");
        assertThat(body).contains("Sun, 14 Feb 2027").contains("Hall, Pune").contains("BK-1A2B3C4D")
                .contains("View your ticket").doesNotContain("<Fest>");
    }

    @Test
    void noTicketButtonWithoutPublicUrl() {
        ReflectionTestUtils.setField(emailService, "publicBaseUrl", "");

        emailService.sendBookingConfirmation(booking);

        assertThat(sentBody("Booking confirmed")).doesNotContain("View your ticket");
    }
}
