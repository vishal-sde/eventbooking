package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.PagedResponse;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.EventService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may reach the organizer and moderation endpoints. */
@WebMvcTest({EventController.class, OrganizerController.class, AdminEventController.class})
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class OrganizerAdminSecurityTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @MockitoBean private EventService eventService;
    @MockitoBean private UserRepository userRepository;

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private PagedResponse<EventDto.Response> emptyPage() {
        return PagedResponse.<EventDto.Response>builder().content(List.of()).page(0).size(20)
                .totalElements(0).totalPages(0).first(true).last(true).build();
    }

    private String createBody() throws Exception {
        return objectMapper.writeValueAsString(EventDto.CreateRequest.builder()
                .name("Fest").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(20))
                .totalSeats(100).ticketPrice(new BigDecimal("100.00")).build());
    }

    @Test
    @DisplayName("organizer can create an event; plain user cannot")
    void createEventByRole() throws Exception {
        when(eventService.create(any(), any())).thenReturn(EventDto.Response.builder().id(1L).build());

        mockMvc.perform(post("/api/events").with(as("ORGANIZER"))
                        .contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/events").with(as("USER"))
                        .contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("event images must be uploaded posters: no scripts, no outside links")
    void imageUrlMustBeAnUploadedPoster() throws Exception {
        for (String url : new String[]{"javascript:alert(1)", "https://tracker.example.com/pixel.jpg"}) {
            String body = objectMapper.writeValueAsString(EventDto.CreateRequest.builder()
                    .name("Fest").venue("Main Ground")
                    .eventDate(LocalDateTime.now().plusDays(20))
                    .totalSeats(100).ticketPrice(new BigDecimal("100.00"))
                    .imageUrl(url).build());

            mockMvc.perform(post("/api/events").with(as("ORGANIZER"))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verify(eventService, never()).create(any(), any());
    }

    @Test
    @DisplayName("an uploaded poster path is an accepted event image")
    void uploadedPosterPathIsAccepted() throws Exception {
        when(eventService.create(any(), any())).thenReturn(EventDto.Response.builder().id(1L).build());
        String body = objectMapper.writeValueAsString(EventDto.CreateRequest.builder()
                .name("Fest").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(20))
                .totalSeats(100).ticketPrice(new BigDecimal("100.00"))
                .imageUrl("/media/12").build());

        mockMvc.perform(post("/api/events").with(as("ORGANIZER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("every response carries the browser security headers")
    void securityHeaders() throws Exception {
        mockMvc.perform(get("/api/organizer/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.containsString("default-src 'self'"),
                                org.hamcrest.Matchers.containsString("frame-ancestors 'none'"),
                                // no 'unsafe-inline' for scripts: injected <script> tags don't run
                                org.hamcrest.Matchers.containsString(
                                        "script-src 'self' https://accounts.google.com/gsi/client https://checkout.razorpay.com;"))))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", org.hamcrest.Matchers.containsString("camera=(self)")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    @DisplayName("moderation queue is admin-only")
    void moderationQueueAdminOnly() throws Exception {
        when(eventService.listForReview(eq(ApprovalStatus.PENDING), eq(0), eq(20))).thenReturn(emptyPage());

        mockMvc.perform(get("/api/admin/events").param("approval", "PENDING").with(as("ADMIN")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/events").with(as("ORGANIZER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/events").with(as("USER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/events")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("only admins can approve or reject")
    void approveRejectAdminOnly() throws Exception {
        when(eventService.approve(1L)).thenReturn(EventDto.Response.builder().id(1L).build());
        when(eventService.reject(eq(1L), any())).thenReturn(EventDto.Response.builder().id(1L).build());

        mockMvc.perform(post("/api/admin/events/1/approve").with(as("ADMIN"))).andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/events/1/approve").with(as("ORGANIZER"))).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/events/1/reject").with(as("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Blurry poster\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/events/1/reject").with(as("ORGANIZER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("rejecting without a reason is a 400")
    void rejectNeedsReason() throws Exception {
        mockMvc.perform(post("/api/admin/events/1/reject").with(as("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"  \"}"))
                .andExpect(status().isBadRequest());
        verify(eventService, never()).reject(anyLong(), any());
    }

    @Test
    @DisplayName("'my events' is for organizers and admins, not plain users")
    void myEventsByRole() throws Exception {
        when(eventService.listMine(any(), eq(0), eq(20))).thenReturn(emptyPage());

        mockMvc.perform(get("/api/organizer/events").with(as("ORGANIZER"))).andExpect(status().isOk());
        mockMvc.perform(get("/api/organizer/events").with(as("USER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/organizer/events")).andExpect(status().isUnauthorized());
    }
}
