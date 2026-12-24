package com.eventbooking.controller;

import com.eventbooking.config.SecurityConfig;
import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;


@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
@TestPropertySource(properties = "app.jwt.secret=test-only-secret-key-at-least-32-characters-long")
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private AuthenticationManager authenticationManager;

    @MockitoBean
    private com.eventbooking.service.EmailLoginService emailLoginService;

    @MockitoBean
    private com.eventbooking.service.LoginGuard loginGuard;

    private UserDto.Response sampleUser() {
        return UserDto.Response.builder()
                .id(1L)
                .name("Jane Doe")
                .email("jane@example.com")
                .phone("9876543210")
                .role(Role.USER)
                .build();
    }

    // ── Passwordless email-code sign-in ──────────────────────────────────────

    @Nested
    @DisplayName("POST /api/auth/email-code")
    class EmailCode {

        @Test
        @DisplayName("is public and always 204, so it doesn't reveal whether the email has an account")
        void startsSignIn() throws Exception {
            mockMvc.perform(post("/api/auth/email-code")
                            .contentType("application/json")
                            .content("{\"email\":\"new@example.com\",\"name\":\"Asha\",\"phone\":\"9876543210\"}"))
                    .andExpect(status().isNoContent());
            verify(emailLoginService).start("new@example.com", "Asha", "9876543210");
        }

        @Test
        @DisplayName("rejects a malformed email or phone")
        void validatesInput() throws Exception {
            mockMvc.perform(post("/api/auth/email-code").contentType("application/json")
                            .content("{\"email\":\"not-an-email\"}"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(post("/api/auth/email-code").contentType("application/json")
                            .content("{\"email\":\"a@example.com\",\"phone\":\"12\"}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(emailLoginService);
        }

        @Test
        @DisplayName("a correct code returns a session token")
        void verifyIssuesToken() throws Exception {
            when(emailLoginService.verify("new@example.com", "123456")).thenReturn(sampleUser());

            mockMvc.perform(post("/api/auth/email-code/verify").contentType("application/json")
                            .content("{\"email\":\"new@example.com\",\"code\":\"123456\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andExpect(jsonPath("$.user.email").value("jane@example.com"));
        }

        @Test
        @DisplayName("a wrong code is a 400 with a readable message")
        void wrongCode() throws Exception {
            when(emailLoginService.verify("new@example.com", "000000"))
                    .thenThrow(new IllegalArgumentException("That code isn't right. Check the latest email and try again."));

            mockMvc.perform(post("/api/auth/email-code/verify").contentType("application/json")
                            .content("{\"email\":\"new@example.com\",\"code\":\"000000\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("That code isn't right. Check the latest email and try again."));
        }
    }

    // ── POST /api/auth/login ─────────────────────────────────────────────────

    @Nested
    @DisplayName("POST /api/auth/login")
    class Login {

        @Test
        @DisplayName("returns 200 with a bearer token on valid credentials")
        void logsIn_withValidCredentials() throws Exception {
            when(authenticationManager.authenticate(any())).thenReturn(
                    new UsernamePasswordAuthenticationToken(
                            "jane@example.com", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
            when(userService.getByEmail("jane@example.com")).thenReturn(sampleUser());

            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"jane@example.com","password":"password123"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andExpect(jsonPath("$.user.email").value("jane@example.com"));
        }

        @Test
        @DisplayName("returns 401 on bad credentials")
        void rejectsLogin_withBadCredentials() throws Exception {
            when(authenticationManager.authenticate(any()))
                    .thenThrow(new BadCredentialsException("Bad credentials"));

            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"jane@example.com","password":"wrongpassword"}
                                    """))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Invalid email or password"));
            verify(loginGuard).recordFailure("jane@example.com");
        }

        @Test
        @DisplayName("a locked account is refused before the password is checked")
        void lockedAccountRefused() throws Exception {
            doThrow(new IllegalStateException("Too many wrong attempts on this account. Try again in 15 minutes."))
                    .when(loginGuard).checkNotLocked("jane@example.com");

            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"Jane@Example.com","password":"password123"}
                                    """))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Too many wrong attempts on this account. Try again in 15 minutes."));
            verifyNoInteractions(authenticationManager);
        }

        @Test
        @DisplayName("an admin with two-step sign-in gets 401 asking for the authenticator code, and no token")
        void adminNeedsAuthenticatorCode() throws Exception {
            when(authenticationManager.authenticate(any())).thenReturn(
                    new UsernamePasswordAuthenticationToken(
                            "boss@example.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
            UserDto.Response admin = UserDto.Response.builder().id(1L).name("Boss").email("boss@example.com")
                    .phone("9876543210").role(Role.ADMIN).build();
            when(userService.getByEmail("boss@example.com")).thenReturn(admin);
            doThrow(new com.eventbooking.exception.SecondFactorRequiredException("Enter the 6-digit code from your authenticator app"))
                    .when(loginGuard).requireSecondFactor(admin, null);

            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"boss@example.com","password":"password123"}
                                    """))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.token").doesNotExist())
                    .andExpect(jsonPath("$.validationErrors.totp").value("required"));
            verify(loginGuard, never()).recordSuccess(any());
        }

        @Test
        @DisplayName("returns 400 when email is not a valid format")
        void rejectsLogin_whenEmailInvalid() throws Exception {
            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"not-an-email","password":"password123"}
                                    """))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authenticationManager);
        }

        @Test
        @DisplayName("returns 400 when password is missing")
        void rejectsLogin_whenPasswordMissing() throws Exception {
            mockMvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content("""
                                    {"email":"jane@example.com"}
                                    """))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(authenticationManager);
        }
    }

    // ── GET /api/auth/me ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("GET /api/auth/me")
    class Me {

        @Test
        @DisplayName("returns 200 with the authenticated user's profile")
        void returnsCurrentUser_whenAuthenticated() throws Exception {
            when(userService.getByEmail("jane@example.com")).thenReturn(sampleUser());

            mockMvc.perform(get("/api/auth/me")
                            .with(jwt()
                                    .jwt(builder -> builder.subject("jane@example.com"))
                                    .authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.email").value("jane@example.com"));
        }

        @Test
        @DisplayName("returns 401 when caller is not authenticated")
        void rejectsMe_whenAnonymous() throws Exception {
            mockMvc.perform(get("/api/auth/me"))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(userService);
        }
    }
}