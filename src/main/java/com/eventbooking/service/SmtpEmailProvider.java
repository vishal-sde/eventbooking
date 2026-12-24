package com.eventbooking.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;

/**
 * Sends through any SMTP relay: Brevo, Resend, Amazon SES, Mailgun, ... Selected with
 * MAIL_PROVIDER=smtp. Connection settings come from SMTP_HOST / SMTP_PORT / SMTP_USERNAME /
 * SMTP_PASSWORD (spring.mail.* in application.yml).
 */
@Component
@ConditionalOnProperty(prefix = "app.mail", name = "provider", havingValue = "smtp")
public class SmtpEmailProvider implements EmailProvider {

    private final JavaMailSender mailSender;
    private final String fromEmail;
    private final String fromName;

    public SmtpEmailProvider(ObjectProvider<JavaMailSender> mailSender,
                             @Value("${spring.mail.host:}") String host,
                             @Value("${app.mail.enabled:false}") boolean enabled,
                             @Value("${app.mail.from-email:}") String fromEmail,
                             @Value("${app.mail.from-name:Evently}") String fromName) {
        // Fail at startup with a clear message rather than on the first signup.
        if (enabled && (host == null || host.isBlank())) {
            throw new IllegalStateException("MAIL_PROVIDER=smtp with MAIL_ENABLED=true needs SMTP_HOST "
                    + "(and SMTP_USERNAME / SMTP_PASSWORD from your email provider)");
        }
        if (enabled && (fromEmail == null || fromEmail.isBlank())) {
            throw new IllegalStateException("MAIL_FROM_EMAIL must be set to an address your email provider has verified");
        }
        this.mailSender = mailSender.getIfAvailable();
        this.fromEmail = fromEmail;
        this.fromName = fromName;
    }

    @Override
    public void send(String to, String subject, String htmlBody) {
        if (mailSender == null) {
            throw new IllegalStateException("SMTP is not configured (SMTP_HOST is empty)");
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(fromEmail, fromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new IllegalStateException("Could not build email: " + e.getMessage(), e);
        }
    }
}
