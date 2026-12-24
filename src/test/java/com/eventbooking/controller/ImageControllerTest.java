package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.ImageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ImageController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class ImageControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private ImageService imageService;
    @MockitoBean private UserRepository userRepository;

    private static RequestPostProcessor as(String role) {
        return jwt().jwt(j -> j.claim("userId", 10)).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static final MockMultipartFile POSTER =
            new MockMultipartFile("file", "poster.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1});

    @Test
    void organizerCanUploadAndGetsAMediaUrl() throws Exception {
        when(imageService.store(eq(10L), any())).thenReturn(42L);

        mockMvc.perform(multipart("/api/organizer/images").file(POSTER).with(as("ORGANIZER")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url").value("/media/42"));
    }

    @Test
    void plainUsersAndAnonymousCannotUpload() throws Exception {
        mockMvc.perform(multipart("/api/organizer/images").file(POSTER).with(as("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/organizer/images").file(POSTER))
                .andExpect(status().isUnauthorized());
        verify(imageService, never()).store(any(), any());
    }

    @Test
    void badFilesAreA400() throws Exception {
        when(imageService.store(eq(10L), any())).thenThrow(new IllegalArgumentException("Only JPEG, PNG or WebP images are allowed"));

        mockMvc.perform(multipart("/api/organizer/images").file(POSTER).with(as("ORGANIZER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Only JPEG, PNG or WebP images are allowed"));
    }

    @Test
    void imagesArePublicAndCachedWithSafeHeaders() throws Exception {
        when(imageService.load(42L)).thenReturn(Optional.of(new ImageService.StoredImage("image/png", new byte[]{1, 2, 3})));

        mockMvc.perform(get("/media/42"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(new byte[]{1, 2, 3}))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")));
    }

    @Test
    void unknownImageIs404() throws Exception {
        when(imageService.load(7L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/media/7")).andExpect(status().isNotFound());
    }
}
