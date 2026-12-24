package com.eventbooking.service;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class SmtpEmailProviderTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JavaMailSender> providerOf(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return provider;
    }

    @Test
    void sendsUtf8HtmlFromTheConfiguredSender() throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        SmtpEmailProvider smtp = new SmtpEmailProvider(providerOf(sender), "smtp-relay.brevo.com", true,
                "hello@evently.in", "Evently");

        smtp.send("asha@example.com", "Booking confirmed — Tech Fest ₹", "<p>Hi</p>");

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        MimeMessage message = sent.getValue();
        assertThat(((InternetAddress) message.getFrom()[0]).getAddress()).isEqualTo("hello@evently.in");
        assertThat(((InternetAddress) message.getFrom()[0]).getPersonal()).isEqualTo("Evently");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("asha@example.com");
        assertThat(message.getSubject()).isEqualTo("Booking confirmed — Tech Fest ₹");
        message.saveChanges();
        assertThat(message.getContentType()).contains("text/html").containsIgnoringCase("utf-8");
    }

    @Test
    void refusesToStartEnabledWithoutHostOrSender() {
        assertThatThrownBy(() -> new SmtpEmailProvider(providerOf(null), "", true, "hello@evently.in", "Evently"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SMTP_HOST");
        assertThatThrownBy(() -> new SmtpEmailProvider(providerOf(mock(JavaMailSender.class)), "smtp.resend.com", true, "", "Evently"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAIL_FROM_EMAIL");
    }

    @Test
    void startsFineWhenMailIsDisabled() {
        new SmtpEmailProvider(providerOf(null), "", false, "", "Evently");
    }
}
