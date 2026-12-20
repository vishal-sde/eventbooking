package com.eventbooking.config;

import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("AdminInitializer")
class AdminInitializerTest {

    private final UserRepository users = mock(UserRepository.class);

    private AdminInitializer initializer(String email, String password) {
        AdminInitializer init = new AdminInitializer(users, mock(PasswordEncoder.class));
        ReflectionTestUtils.setField(init, "email", email);
        ReflectionTestUtils.setField(init, "password", password);
        ReflectionTestUtils.setField(init, "name", "Administrator");
        return init;
    }

    @Test
    @DisplayName("refuses to start when a password is set but no admin email (no default mailbox)")
    void passwordWithoutEmail() {
        assertThatThrownBy(() -> initializer("", "long-enough-password").run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_EMAIL");
        verify(users, never()).save(any());
    }

    @Test
    @DisplayName("refuses to start when an email is set but no password")
    void emailWithoutPassword() {
        assertThatThrownBy(() -> initializer("admin@example.com", "").run())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("does nothing when neither is set")
    void neitherSet() {
        assertThatCode(() -> initializer("", "").run()).doesNotThrowAnyException();
        verifyNoInteractions(users);
    }

    @Test
    @DisplayName("creates the admin when both are set")
    void bothSet() {
        when(users.existsByEmail("admin@example.com")).thenReturn(false);
        initializer("admin@example.com", "long-enough-password").run();
        verify(users).save(any());
    }
}
