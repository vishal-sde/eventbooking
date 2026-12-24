package com.eventbooking.service;

import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.exception.EmailNotVerifiedException;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserService.becomeOrganizer()")
class UserOrganizerTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private EmailService emailService;
    @Mock private OtpService otpService;
    @Mock private PasswordResetService passwordResetService;
    @InjectMocks private UserService userService;

    private User user(Role role, boolean verified) {
        return User.builder().id(7L).name("Asha").email("asha@example.com").phone("9876543210")
                .password("hash").role(role).emailVerified(verified).build();
    }

    @Test
    @DisplayName("promotes a verified USER to ORGANIZER")
    void promotesUser() {
        when(userRepository.findByEmail("asha@example.com")).thenReturn(Optional.of(user(Role.USER, true)));
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        UserDto.Response response = userService.becomeOrganizer(" Asha@Example.com ");

        assertThat(response.getRole()).isEqualTo(Role.ORGANIZER);
    }

    @Test
    @DisplayName("an admin is never downgraded")
    void adminUnchanged() {
        when(userRepository.findByEmail("asha@example.com")).thenReturn(Optional.of(user(Role.ADMIN, true)));

        assertThat(userService.becomeOrganizer("asha@example.com").getRole()).isEqualTo(Role.ADMIN);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("an unverified email cannot become an organizer")
    void unverifiedRejected() {
        when(userRepository.findByEmail("asha@example.com")).thenReturn(Optional.of(user(Role.USER, false)));

        assertThatThrownBy(() -> userService.becomeOrganizer("asha@example.com"))
                .isInstanceOf(EmailNotVerifiedException.class);
        verify(userRepository, never()).save(any());
    }
}
