package com.eventbooking.config;

import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("TokenStateValidator")
class TokenStateValidatorTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TokenStateValidator validator = new TokenStateValidator(users);

    private static User user(int tokenVersion, Role role) {
        return User.builder().id(1L).email("jane@example.com").role(role).tokenVersion(tokenVersion).build();
    }

    private static Jwt token(Object version, String role) {
        Jwt.Builder builder = Jwt.withTokenValue("t").header("alg", "HS256")
                .subject("jane@example.com")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim("roles", List.of(role));
        if (version != null) {
            builder.claim(TokenStateValidator.TOKEN_VERSION_CLAIM, version);
        }
        return builder.build();
    }

    @Test
    @DisplayName("accepts a token whose version and role match the user")
    void accepts() {
        when(users.findByEmail("jane@example.com")).thenReturn(Optional.of(user(2, Role.USER)));
        assertThat(validator.validate(token(2, "USER")).hasErrors()).isFalse();
    }

    @Test
    @DisplayName("rejects a token issued before a password reset")
    void rejectsOldVersion() {
        when(users.findByEmail("jane@example.com")).thenReturn(Optional.of(user(3, Role.USER)));
        assertThat(validator.validate(token(2, "USER")).hasErrors()).isTrue();
    }

    @Test
    @DisplayName("rejects an ADMIN token after the user was demoted")
    void rejectsStaleRole() {
        when(users.findByEmail("jane@example.com")).thenReturn(Optional.of(user(0, Role.USER)));
        assertThat(validator.validate(token(0, "ADMIN")).hasErrors()).isTrue();
    }

    @Test
    @DisplayName("rejects a token for a deleted user")
    void rejectsDeletedUser() {
        when(users.findByEmail("jane@example.com")).thenReturn(Optional.empty());
        assertThat(validator.validate(token(0, "USER")).hasErrors()).isTrue();
    }

    @Test
    @DisplayName("rejects a token without a version claim (issued before revocation existed)")
    void rejectsMissingVersion() {
        when(users.findByEmail("jane@example.com")).thenReturn(Optional.of(user(0, Role.USER)));
        assertThat(validator.validate(token(null, "USER")).hasErrors()).isTrue();
    }
}
