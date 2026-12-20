package com.eventbooking.config;

import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

/**
 * Makes our self-issued JWTs revocable. A signed token alone stays valid until it expires, even
 * after the password is reset, the user is demoted, or the account is deleted. This validator
 * checks each token against the user's current state:
 * <ul>
 *   <li>the user must still exist;</li>
 *   <li>the token's version must equal the user's current {@code tokenVersion}
 *       (bumped on every password reset/change);</li>
 *   <li>the token's roles must equal the user's current role, so a demotion takes effect
 *       immediately instead of up to {@code JWT_EXPIRATION_MINUTES} later.</li>
 * </ul>
 * Cost: one primary-key-indexed lookup by email per authenticated request.
 */
public class TokenStateValidator implements OAuth2TokenValidator<Jwt> {

    public static final String TOKEN_VERSION_CLAIM = "tv";

    private static final OAuth2Error REVOKED =
            new OAuth2Error("invalid_token", "Token is no longer valid", null);

    private final UserRepository userRepository;

    public TokenStateValidator(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        String subject = token.getSubject();
        Object version = token.getClaims().get(TOKEN_VERSION_CLAIM);
        if (subject == null || !(version instanceof Number tokenVersion)) {
            return OAuth2TokenValidatorResult.failure(REVOKED);
        }
        User user = userRepository.findByEmail(subject.trim().toLowerCase()).orElse(null);
        if (user == null || user.getTokenVersion() != tokenVersion.intValue()) {
            return OAuth2TokenValidatorResult.failure(REVOKED);
        }
        List<String> roles = token.getClaimAsStringList("roles");
        if (roles == null || !roles.equals(List.of(user.getRole().name()))) {
            return OAuth2TokenValidatorResult.failure(REVOKED);
        }
        return OAuth2TokenValidatorResult.success();
    }
}
