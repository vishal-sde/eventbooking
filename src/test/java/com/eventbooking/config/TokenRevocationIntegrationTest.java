package com.eventbooking.config;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.*;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Token revocation through the real JwtDecoder")
class TokenRevocationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private JwtEncoder jwtEncoder;
    @Autowired private JwtDecoder jwtDecoder;
    @Autowired private UserRepository userRepository;

    private String tokenFor(User user) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("eventbooking")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .subject(user.getEmail())
                .claim("roles", List.of(user.getRole().name()))
                .claim(TokenStateValidator.TOKEN_VERSION_CLAIM, user.getTokenVersion())
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }

    @Test
    @DisplayName("a token stops being accepted once the user's tokenVersion is bumped")
    void bumpRevokes() {
        // Own user: other integration tests share this database and some call userRepository.deleteAll(),
        // so this test must not depend on the bootstrap admin (or any other row) still existing.
        User user = userRepository.save(User.builder()
                .name("Revocation Test")
                .email("revocation-" + java.util.UUID.randomUUID() + "@test.invalid")
                .phone("9876543210")
                .password("$2a$10$unused")
                .role(Role.USER)
                .emailVerified(true)
                .build());
        try {
            String token = tokenFor(user);
            assertThatCode(() -> jwtDecoder.decode(token)).doesNotThrowAnyException();

            user.setTokenVersion(user.getTokenVersion() + 1);
            userRepository.save(user);

            assertThatThrownBy(() -> jwtDecoder.decode(token)).isInstanceOf(JwtValidationException.class);
            assertThatCode(() -> jwtDecoder.decode(tokenFor(user))).doesNotThrowAnyException();
        } finally {
            userRepository.deleteById(user.getId());
        }
    }
}
