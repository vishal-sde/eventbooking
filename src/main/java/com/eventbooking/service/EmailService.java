package com.eventbooking.service;

import com.eventbooking.entity.Booking;
import com.eventbooking.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;


@Service
@RequiredArgsConstructor
@Slf4j
public class EmailService {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("EEE, d MMM yyyy · h:mm a", java.util.Locale.ENGLISH);

    private final EmailProvider emailProvider;

    @Value("${app.mail.enabled:false}")
    private boolean mailEnabled;

    @Value("${app.public-base-url:}")
    private String publicBaseUrl;

    @Async
    public void sendPasswordChangedNotice(String toEmail) {
        String subject = "Your Evently password was changed";
        String body = wrap(
                "Password changed",
                "The password for " + escape(toEmail) + " was just reset. If this wasn't you, "
                        + "contact support immediately — your account may be at risk.",
                ""
        );
        send(toEmail, subject, body);
    }

    @Async
    public void sendPasswordResetEmail(String toEmail, String otp) {
        String subject = "Reset your Evently password";
        String details = """
                <div style="text-align:center;margin:22px 0">
                  <span style="display:inline-block;font:800 32px 'DM Sans',Arial,sans-serif;letter-spacing:.35em;padding:14px 22px;background:#f6f4ee;border-radius:12px">%s</span>
                </div>
                """.formatted(otp);
        String body = wrap(
                "Reset your password",
                "Use the code below to reset the password for " + escape(toEmail)
                        + ". It expires in 15 minutes. If you didn't request this, you can ignore this email.",
                details
        );
        send(toEmail, subject, body);
    }

    @Async
    public void sendOtpEmail(String toEmail, String otp) {
        String subject = "Verify your Evently account";
        String details = """
                <div style="text-align:center;margin:22px 0">
                  <span style="display:inline-block;font:800 32px 'DM Sans',Arial,sans-serif;letter-spacing:.35em;padding:14px 22px;background:#f6f4ee;border-radius:12px">%s</span>
                </div>
                """.formatted(otp);
        String body = wrap(
                "Verify your email",
                "Use the code below to verify " + escape(toEmail) + ". It expires in 10 minutes.",
                details
        );
        send(toEmail, subject, body);
    }

    @Async
    public void sendRegistrationConfirmation(User user) {
        String subject = "Welcome to Evently, " + user.getName() + "!";
        String body = wrap(
                "Welcome aboard, " + escape(user.getName()) + " 🎉",
                "Your Evently account is ready. Start browsing events and book your first experience whenever you're ready.",
                null
        );
        send(user.getEmail(), subject, body);
    }

    @Async
    public void sendBookingConfirmation(Booking booking) {
        User user = booking.getUser();
        var event = booking.getEvent();
        String subject = "Booking confirmed — " + event.getName();
        String details = """
                <table style="width:100%%;border-collapse:collapse;margin:18px 0;font-size:14px">
                    <tr><td style="padding:8px 0;color:#66706c">Booking ref</td><td style="padding:8px 0;text-align:right;font-weight:700">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Event</td><td style="padding:8px 0;text-align:right;font-weight:700">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Venue</td><td style="padding:8px 0;text-align:right">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Date &amp; time</td><td style="padding:8px 0;text-align:right">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Seats</td><td style="padding:8px 0;text-align:right">%d</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">%s</td><td style="padding:8px 0;text-align:right;font-weight:700">%s</td></tr>
                </table>
                %s
                """.formatted(
                escape(booking.getBookingRef()),
                escape(event.getName()),
                escape(event.getVenue() + (event.getCity() != null ? ", " + event.getCity() : "")),
                event.getEventDate().format(DATE_FORMAT),
                booking.getSeatsBooked(),
                booking.getTotalAmount().signum() == 0 ? "Entry" : "Amount paid",
                booking.getTotalAmount().signum() == 0 ? "Free" : "₹" + String.format("%.2f", booking.getTotalAmount()),
                ticketButton()
        );
        String body = wrap(
                "You're going! 🎟️",
                "Your booking for <strong>" + escape(event.getName()) + "</strong> is confirmed. "
                        + "Open your QR ticket under My bookings and show it at the entrance. Your booking reference works too.",
                details
        );
        send(user.getEmail(), subject, body);
    }

    @Async
    public void sendLoginCode(String toEmail, String code) {
        String subject = code + " is your Evently sign-in code";
        String details = """
                <div style="text-align:center;margin:22px 0">
                  <span style="display:inline-block;font:800 32px 'DM Sans',Arial,sans-serif;letter-spacing:.35em;padding:14px 22px;background:#f6f4ee;border-radius:12px">%s</span>
                </div>
                """.formatted(code);
        String body = wrap(
                "Your sign-in code",
                "Enter this code on Evently to continue. It expires in 10 minutes. "
                        + "If you didn't ask for it, you can ignore this email: nobody can sign in without it.",
                details
        );
        send(toEmail, subject, body);
    }

        /** Sent when someone registers for an event that needs the organizer's approval. */
    @Async
    public void sendApplicationReceived(Booking booking) {
        var event = booking.getEvent();
        String subject = "Registration received: " + event.getName();
        String body = wrap(
                "You're on the list for review",
                "Thanks for registering for <strong>" + escape(event.getName()) + "</strong> on "
                        + event.getEventDate().format(DATE_FORMAT) + ". The organizer reviews every registration; "
                        + "we'll email you as soon as they decide. Your ticket comes with the approval email.",
                null
        );
        send(booking.getUser().getEmail(), subject, body);
    }

    /** Sent when the organizer does not approve a registration. */
    @Async
    public void sendApplicationDeclined(Booking booking) {
        var event = booking.getEvent();
        String subject = "Update on your registration for " + event.getName();
        String body = wrap(
                "Not this time",
                "Thanks for your interest in <strong>" + escape(event.getName()) + "</strong>. The organizer "
                        + "couldn't offer you a place this time, usually because there were more registrations than seats. "
                        + "We hope to see you at a future event.",
                null
        );
        send(booking.getUser().getEmail(), subject, body);
    }

    /** Sent by EventReminderJob roughly a day before the event. */
    @Async
    public void sendEventReminder(Booking booking) {
        User user = booking.getUser();
        var event = booking.getEvent();
        String subject = "Coming up: " + event.getName();
        String details = """
                <table style="width:100%%;border-collapse:collapse;margin:18px 0;font-size:14px">
                    <tr><td style="padding:8px 0;color:#66706c">When</td><td style="padding:8px 0;text-align:right;font-weight:700">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Where</td><td style="padding:8px 0;text-align:right">%s</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Seats</td><td style="padding:8px 0;text-align:right">%d</td></tr>
                    <tr><td style="padding:8px 0;color:#66706c">Booking ref</td><td style="padding:8px 0;text-align:right">%s</td></tr>
                </table>
                %s
                """.formatted(
                event.getEventDate().format(DATE_FORMAT),
                escape(event.getVenue() + (event.getCity() != null ? ", " + event.getCity() : "")),
                booking.getSeatsBooked(),
                escape(booking.getBookingRef()),
                ticketButton()
        );
        String body = wrap(
                "See you soon, " + escape(user.getName()),
                "<strong>" + escape(event.getName()) + "</strong> is coming up. Open your ticket before you leave, "
                        + "so it loads even if the venue has no signal. Can't make it any more? Cancel your RSVP in "
                        + "My bookings so someone else can have the seat.",
                details
        );
        send(user.getEmail(), subject, body);
    }

    /** Sent to everyone with a confirmed booking when an event's date or venue changes. */
    @Async
    public void sendEventChanged(String toEmail, String userName, String eventName, String bookingRef,
                                 java.time.LocalDateTime oldDate, java.time.LocalDateTime newDate,
                                 String oldWhere, String newWhere) {
        String subject = "Changed: " + eventName;
        StringBuilder rows = new StringBuilder();
        if (!oldDate.equals(newDate)) {
            rows.append(changeRow("When", oldDate.format(DATE_FORMAT), newDate.format(DATE_FORMAT)));
        }
        if (!java.util.Objects.equals(oldWhere, newWhere)) {
            rows.append(changeRow("Where", oldWhere, newWhere));
        }
        String details = """
                <table style="width:100%%;border-collapse:collapse;margin:18px 0;font-size:14px">%s
                    <tr><td style="padding:8px 0;color:#66706c">Booking ref</td><td style="padding:8px 0;text-align:right">%s</td></tr>
                </table>
                %s
                """.formatted(rows, escape(bookingRef), ticketButton());
        String body = wrap(
                "Hi " + escape(userName) + ", your event has changed",
                "The organizer of <strong>" + escape(eventName) + "</strong> changed the details below. "
                        + "Your booking is still valid. If you can no longer go, cancel it in My bookings, "
                        + "or contact the organizer about a refund.",
                details
        );
        send(toEmail, subject, body);
    }

    private String changeRow(String label, String before, String after) {
        return """
                <tr><td style="padding:8px 0;color:#66706c">%s</td><td style="padding:8px 0;text-align:right">                <s style="color:#9aa19e">%s</s><br><strong>%s</strong></td></tr>""".formatted(label, escape(before), escape(after));
    }

    /** A "View your ticket" button, when the public URL is configured. */
    private String ticketButton() {
        if (publicBaseUrl == null || publicBaseUrl.isBlank()) {
            return "";
        }
        String url = publicBaseUrl.replaceAll("/+$", "") + "/#dashboard";
        return """
                <p style="text-align:center;margin:22px 0 6px"><a href="%s" style="display:inline-block;background:#17201d;color:#fff;text-decoration:none;font-weight:700;padding:12px 22px;border-radius:999px">View your ticket</a></p>
                """.formatted(escape(url));
    }

    private void send(String to, String subject, String htmlBody) {
        if (!mailEnabled) {
            log.info("[email disabled] Would send \"{}\" to {}", subject, to);
            return;
        }
        try {
            emailProvider.send(to, subject, htmlBody);
            log.info("Sent email \"{}\" to {}", subject, to);
        } catch (Exception ex) {
            log.error("Failed to send email \"{}\" to {}: {}", subject, to, ex.getMessage());
        }
    }

    private String wrap(String heading, String intro, String extraHtml) {
        return """
                <div style="font-family:'DM Sans',Arial,sans-serif;background:#f6f4ee;padding:32px">
                  <div style="max-width:520px;margin:0 auto;background:#fff;border-radius:16px;padding:32px;color:#17201d">
                    <p style="color:#66706c;font-weight:700;letter-spacing:.04em;text-transform:uppercase;font-size:12px;margin:0 0 8px">Evently</p>
                    <h1 style="font-size:22px;margin:0 0 14px">%s</h1>
                    <p style="font-size:14px;line-height:1.7;margin:0 0 4px">%s</p>
                    %s
                    <p style="color:#66706c;font-size:12px;margin-top:28px">See you there!<br>— The Evently team</p>
                  </div>
                </div>
                """.formatted(heading, intro, extraHtml == null ? "" : extraHtml);
    }

    private String escape(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
