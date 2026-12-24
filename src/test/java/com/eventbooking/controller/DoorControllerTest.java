package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.DoorDto;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.DoorLinkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DoorController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class DoorControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private DoorLinkService doorLinkService;
    @MockitoBean private UserRepository userRepository;

    private static RequestPostProcessor as(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void volunteersNeedNoAccountJustTheLinkSecret() throws Exception {
        when(doorLinkService.session("secret-123")).thenReturn(
                new DoorDto.Session(5L, "Meetup", "Cafe", LocalDateTime.now(), "Gate 2", 40, 12));
        when(doorLinkService.checkIn(eq("secret-123"), any())).thenReturn(
                CheckInDto.Result.of(CheckInDto.Outcome.INVALID, "Not a valid Evently ticket"));

        mockMvc.perform(get("/api/door/session").header("X-Door-Token", "secret-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("Gate 2"))
                .andExpect(jsonPath("$.checkedInSeats").value(12));
        mockMvc.perform(post("/api/door/check-in").header("X-Door-Token", "secret-123")
                        .contentType("application/json").content("{\"bookingRef\":\"BK-1\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void aDeadLinkIsA403WithAReadableMessage() throws Exception {
        when(doorLinkService.session(any())).thenThrow(new AccessDeniedException("This door link has been turned off or has expired. Ask the organizer for a new one."));

        mockMvc.perform(get("/api/door/session").header("X-Door-Token", "old"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("turned off")));
    }

    @Test
    void onlyOrganizersManageLinks() throws Exception {
        when(doorLinkService.create(eq(5L), eq("Gate 2"), any()))
                .thenReturn(new DoorDto.Created(1L, "Gate 2", "tok", LocalDateTime.now()));

        mockMvc.perform(post("/api/organizer/events/5/door-links").with(as("ORGANIZER"))
                        .contentType("application/json").content("{\"label\":\"Gate 2\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").value("tok"));
        mockMvc.perform(post("/api/organizer/events/5/door-links").with(as("USER"))
                        .contentType("application/json").content("{\"label\":\"Gate 2\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/organizer/events/5/door-links").with(as("ORGANIZER"))
                        .contentType("application/json").content("{\"label\":\" \"}"))
                .andExpect(status().isBadRequest());
    }
}
