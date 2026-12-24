package com.eventbooking.service;

import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.exception.SecondFactorRequiredException;
import com.eventbooking.security.Totp;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Extra protection for password sign-in:
 * <ul>
 *   <li>Per-account lockout: 10 wrong passwords within 15 minutes lock the account for the rest of
 *       that window, whichever IP addresses the guesses come from (per-IP limits alone can be
 *       spread across many addresses).</li>
 *   <li>Admin two-step sign-in: when {@code app.admin.totp-secret} is set, an admin also needs the
 *       current code from an authenticator app. Then neither a stolen password nor control of the
 *       admin mailbox (password reset) is enough on its own. Each code works once.</li>
 * </ul>
 */
@Service
@Slf4j
public class LoginGuard {

    static final int MAX_FAILURES = 10;
    static final Duration LOCK_WINDOW = Duration.ofMinutes(15);

    private final RedissonClient redisson;
    private final String adminTotpSecret;

    public LoginGuard(RedissonClient redisson, @Value("${app.admin.totp-secret:}") String adminTotpSecret) {
        this.redisson = redisson;
        this.adminTotpSecret = adminTotpSecret == null ? "" : adminTotpSecret.trim();
        if (!this.adminTotpSecret.isEmpty()) {
            Totp.decodeBase32(this.adminTotpSecret);   // fail at startup on a malformed secret
        }
    }

    public boolean adminTwoStepEnabled() {
        return !adminTotpSecret.isEmpty();
    }

    /** Refuses before the password is even checked while the account is locked. */
    public void checkNotLocked(String email) {
        if (failures(email).get() >= MAX_FAILURES) {
            throw new IllegalStateException("Too many wrong attempts on this account. Try again in 15 minutes.");
        }
    }

    public void recordFailure(String email) {
        RAtomicLong counter = failures(email);
        long count = counter.incrementAndGet();
        if (count == 1) {
            counter.expire(LOCK_WINDOW);
        }
        if (count == MAX_FAILURES) {
            log.warn("Account locked for {} minutes after {} wrong sign-in attempts", LOCK_WINDOW.toMinutes(), count);
        }
    }

    public void recordSuccess(String email) {
        failures(email).delete();
    }

    /** For an admin with two-step sign-in on, checks the authenticator code (once per code). */
    public void requireSecondFactor(UserDto.Response user, String code) {
        if (user.getRole() != Role.ADMIN || !adminTwoStepEnabled()) {
            return;
        }
        if (code == null || code.isBlank()) {
            throw new SecondFactorRequiredException("Enter the 6-digit code from your authenticator app");
        }
        OptionalLong step = Totp.matchingStep(adminTotpSecret, code, Instant.now().getEpochSecond());
        if (step.isEmpty()) {
            recordFailure(user.getEmail());
            throw new SecondFactorRequiredException("That authenticator code isn't right. Try the current one.");
        }
        RBucket<String> used = redisson.getBucket("totp-used:" + key(user.getEmail()) + ":" + step.getAsLong());
        if (!used.setIfAbsent("1", Duration.ofMinutes(3))) {
            throw new SecondFactorRequiredException("That code was already used. Wait for the next one.");
        }
    }

    private RAtomicLong failures(String email) {
        return redisson.getAtomicLong("login-failures:" + key(email));
    }

    private static String key(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
