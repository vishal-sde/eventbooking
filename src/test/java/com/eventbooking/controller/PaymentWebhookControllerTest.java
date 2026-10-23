package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.exception.PaymentVerificationException;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.PaymentWebhookService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentWebhookController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class PaymentWebhookControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private PaymentWebhookService webhookService;
    @MockitoBean private UserRepository userRepository;

    @Test
    @DisplayName("is reachable without a login and passes the raw body and headers through unchanged")
    void passesRawBodyThrough() throws Exception {
        // odd spacing on purpose: the bytes must reach the service exactly as sent
        byte[] body = "{ \"event\" :  \"payment.captured\" }".getBytes(StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/webhooks/payments")
                        .header("X-Razorpay-Signature", "abc123")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<byte[]> bodyCaptor = ArgumentCaptor.forClass(byte[].class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> headerCaptor = ArgumentCaptor.forClass(Map.class);
        verify(webhookService).handle(bodyCaptor.capture(), headerCaptor.capture());

        assertThat(bodyCaptor.getValue()).isEqualTo(body);
        assertThat(headerCaptor.getValue()).containsEntry("x-razorpay-signature", "abc123");
    }

    @Test
    @DisplayName("returns 400 when the signature is invalid")
    void invalidSignatureIs400() throws Exception {
        doThrow(new PaymentVerificationException("Invalid webhook signature"))
                .when(webhookService).handle(any(), any());

        mockMvc.perform(post("/api/webhooks/payments")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }
}