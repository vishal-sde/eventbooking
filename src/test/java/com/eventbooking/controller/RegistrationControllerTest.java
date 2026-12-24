package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.dto.RegistrationDto;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.RegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(RegistrationController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class RegistrationControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RegistrationService registrationService;
    @MockitoBean private UserRepository userRepository;

    private static RequestPostProcessor as(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void organizerCanDecideInBulk() throws Exception {
        when(registrationService.decide(eq(5L), eq(RegistrationDto.Decision.APPROVE), eq(List.of("BK-1", "BK-2")), any()))
                .thenReturn(new RegistrationDto.DecisionResult(2, 0, List.of(), 8));

        mockMvc.perform(post("/api/organizer/events/5/registrations/decisions").with(as("ORGANIZER"))
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\",\"bookingRefs\":[\"BK-1\",\"BK-2\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approved").value(2))
                .andExpect(jsonPath("$.availableSeats").value(8));
    }

    @Test
    void plainUsersCannotSeeOrDecide() throws Exception {
        mockMvc.perform(get("/api/organizer/events/5/registrations").with(as("USER"))).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/organizer/events/5/registrations/decisions").with(as("USER"))
                        .contentType("application/json").content("{\"decision\":\"APPROVE\",\"bookingRefs\":[\"BK-1\"]}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(registrationService);
    }

    @Test
    void emptyOrUnknownDecisionsAreRejected() throws Exception {
        mockMvc.perform(post("/api/organizer/events/5/registrations/decisions").with(as("ORGANIZER"))
                        .contentType("application/json").content("{\"decision\":\"APPROVE\",\"bookingRefs\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/organizer/events/5/registrations/decisions").with(as("ORGANIZER"))
                        .contentType("application/json").content("{\"bookingRefs\":[\"BK-1\"]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(registrationService);
    }
}
