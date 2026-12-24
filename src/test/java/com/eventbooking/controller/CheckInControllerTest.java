package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.CheckInService;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CheckInController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class CheckInControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private CheckInService checkInService;
    @MockitoBean private UserRepository userRepository;

    private static RequestPostProcessor as(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void organizersCanScanAndPlainUsersCannot() throws Exception {
        when(checkInService.checkIn(eq(5L), any(), any()))
                .thenReturn(CheckInDto.Result.of(CheckInDto.Outcome.INVALID, "Not a valid Evently ticket"));
        String body = "{\"token\":\"EVT1.BK-1.x\"}";

        mockMvc.perform(post("/api/organizer/events/5/check-in").with(as("ORGANIZER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("INVALID"));
        mockMvc.perform(post("/api/organizer/events/5/check-in").with(as("USER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/organizer/events/5/check-in")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void attendeeListIsForOrganizersOnly() throws Exception {
        mockMvc.perform(get("/api/organizer/events/5/attendees").with(as("USER")))
                .andExpect(status().isForbidden());
        verify(checkInService, never()).attendees(anyLong(), any());
    }

    @Test
    void csvDownloadIsAnAttachmentForOrganizers() throws Exception {
        when(checkInService.attendeesCsv(eq(5L), any())).thenReturn("\uFEFFName\r\n");

        mockMvc.perform(get("/api/organizer/events/5/attendees.csv").with(as("ORGANIZER")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"attendees-event-5.csv\""))
                .andExpect(content().contentTypeCompatibleWith("text/csv"));
        mockMvc.perform(get("/api/organizer/events/5/attendees.csv").with(as("USER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void ticketNeedsLogin() throws Exception {
        when(checkInService.ticket("BK-1A2B3C4D")).thenReturn(new CheckInDto.Ticket("BK-1A2B3C4D", "EVT1.BK-1A2B3C4D.sig"));

        mockMvc.perform(get("/api/bookings/BK-1A2B3C4D/ticket")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings/BK-1A2B3C4D/ticket").with(as("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("EVT1.BK-1A2B3C4D.sig"));
    }
}
