package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.exception.SecondFactorRequiredException;
import com.eventbooking.security.Totp;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Account lockout and admin authenticator codes, against real Redis. */
class LoginGuardIntegrationTest extends AbstractIntegrationTest {

    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Autowired private RedissonClient redisson;

    private static String email() {
        return "guard-" + UUID.randomUUID() + "@test.com";
    }

    private static UserDto.Response user(String email, Role role) {
        return UserDto.Response.builder().id(1L).name("X").email(email).phone("9876543210").role(role).build();
    }

    /** The code an authenticator app would show right now. */
    private static String currentCode() {
        return Totp.codeFor(SECRET, Instant.now().getEpochSecond());
    }

    @Test
    void tenWrongPasswordsLockTheAccountWhateverTheIp() {
        LoginGuard guard = new LoginGuard(redisson, "");
        String email = email();
        for (int i = 0; i < LoginGuard.MAX_FAILURES - 1; i++) {
            guard.recordFailure(email);
        }
        assertThatCode(() -> guard.checkNotLocked(email)).doesNotThrowAnyException();
        guard.recordFailure(email);
        assertThatThrownBy(() -> guard.checkNotLocked(email.toUpperCase()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Too many wrong attempts");

        guard.recordSuccess(email);
        assertThatCode(() -> guard.checkNotLocked(email)).doesNotThrowAnyException();
    }

    @Test
    void adminNeedsAValidCodeAndEachCodeWorksOnce() {
        LoginGuard guard = new LoginGuard(redisson, SECRET);
        UserDto.Response admin = user(email(), Role.ADMIN);

        assertThatThrownBy(() -> guard.requireSecondFactor(admin, null)).isInstanceOf(SecondFactorRequiredException.class);
        assertThatThrownBy(() -> guard.requireSecondFactor(admin, "000000")).isInstanceOf(SecondFactorRequiredException.class);

        String code = currentCode();
        assertThatCode(() -> guard.requireSecondFactor(admin, code)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireSecondFactor(admin, code))
                .isInstanceOf(SecondFactorRequiredException.class).hasMessageContaining("already used");
    }

    @Test
    void organizersAndAttendeesDontNeedACode() {
        LoginGuard guard = new LoginGuard(redisson, SECRET);
        assertThatCode(() -> guard.requireSecondFactor(user(email(), Role.ORGANIZER), null)).doesNotThrowAnyException();
        assertThatCode(() -> guard.requireSecondFactor(user(email(), Role.USER), null)).doesNotThrowAnyException();
    }

    @Test
    void aMalformedSecretStopsStartup() {
        assertThatThrownBy(() -> new LoginGuard(redisson, "not base32!")).isInstanceOf(IllegalArgumentException.class);
    }
}
