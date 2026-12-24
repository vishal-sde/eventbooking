package com.eventbooking.web;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventPageController.class)
@Import({SecurityConfig.class, EventPageRenderer.class})
@EnableWebSecurity
@TestPropertySource(properties = {
        "app.jwt.secret=test-only-secret-key-at-least-32-characters-long",
        "app.public-base-url=https://evently.in/"
})
class EventPageControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private EventRepository eventRepository;
    @MockitoBean private UserRepository userRepository;

    private Event event;

    @BeforeEach
    void setUp() {
        event = Event.builder()
                .id(42L).name("Tech Fest").venue("Main Ground")
                .eventDate(LocalDateTime.now().plusDays(10))
                .totalSeats(100).availableSeats(40)
                .ticketPrice(new BigDecimal("299.00"))
                .status(Status.UPCOMING).approvalStatus(ApprovalStatus.APPROVED)
                .updatedAt(LocalDateTime.of(2026, 12, 1, 10, 0))
                .build();
    }

    @Test
    void approvedEventIsPublicWithPreviewTags() throws Exception {
        when(eventRepository.findById(42L)).thenReturn(Optional.of(event));

        mockMvc.perform(get("/e/42-tech-fest"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(containsString("content=\"https://evently.in/e/42-tech-fest\"")));
    }

    @Test
    void wrongOrMissingSlugRedirectsToCanonical() throws Exception {
        when(eventRepository.findById(42L)).thenReturn(Optional.of(event));

        mockMvc.perform(get("/e/42-old-name"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string("Location", "/e/42-tech-fest"));
        mockMvc.perform(get("/e/42"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string("Location", "/e/42-tech-fest"));
    }

    @Test
    void pendingRejectedOrMissingEventsAre404WithoutEventData() throws Exception {
        event.setApprovalStatus(ApprovalStatus.PENDING);
        when(eventRepository.findById(42L)).thenReturn(Optional.of(event));
        when(eventRepository.findById(7L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/e/42-tech-fest"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("Tech Fest"))));
        mockMvc.perform(get("/e/7-anything")).andExpect(status().isNotFound());
        mockMvc.perform(get("/e/not-a-number")).andExpect(status().isNotFound());
    }

    @Test
    void sitemapListsUpcomingApprovedEvents() throws Exception {
        when(eventRepository.findPublicUpcoming(any(), any())).thenReturn(List.of(event));

        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<loc>https://evently.in/e/42-tech-fest</loc>")))
                .andExpect(content().string(containsString("<lastmod>2026-12-01</lastmod>")));
    }

    @Test
    void robotsPointsAtSitemapAndHidesApi() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Disallow: /api/")))
                .andExpect(content().string(containsString("Sitemap: https://evently.in/sitemap.xml")));
    }

    @Test
    void volunteerDoorPageIsPublicButNotIndexed() throws Exception {
        mockMvc.perform(get("/door"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }
}

