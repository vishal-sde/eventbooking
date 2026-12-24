package com.eventbooking.service;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.CertificateMode;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;

import java.time.LocalDateTime;

/**
 * Who may have a certificate, in one place: the download, the ticket's "Certificate" button and
 * the public verify page all ask these. Rules are checked live, so an organizer who turns
 * certificates off (or cancels the event) withdraws them, and verify links stop confirming them.
 */
public final class CertificateRules {

    private CertificateRules() {
    }

    /** Certificates are on and the event has started (and wasn't cancelled). */
    public static boolean eventReady(Event event, LocalDateTime now) {
        return event != null
                && event.getCertificates() != null && event.getCertificates() != CertificateMode.OFF
                && event.getStatus() != Status.CANCELLED
                && event.getEventDate() != null && !now.isBefore(event.getEventDate());
    }

    /** This booking gets a participation certificate. */
    public static boolean participation(Booking booking, LocalDateTime now) {
        Event event = booking.getEvent();
        return eventReady(event, now)
                && booking.getStatus() == BookingStatus.CONFIRMED
                && (event.getCertificates() == CertificateMode.EVERYONE || booking.getCheckedInAt() != null);
    }

    /** An award on this booking can be downloaded and verified. */
    public static boolean award(Booking booking, LocalDateTime now) {
        return eventReady(booking.getEvent(), now) && booking.getStatus() == BookingStatus.CONFIRMED;
    }
}
