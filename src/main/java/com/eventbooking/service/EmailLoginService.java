package com.eventbooking.service;

import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

/**
 * Passwordless sign-in for attendees: someone opening an event link enters name, email and phone,
 * gets a 6-digit code by email, and is signed in (their account created the first time).
 *
 * Safety:
 * - Responses never reveal whether an email has an account.
 * - At most {@link CodeAttemptLimiter#MAX_ATTEMPTS} guesses per code; per-IP limits are in RateLimitFilter.
 * - A new code can be requested at most once a minute per email, so nobody can flood an inbox.
 * - Admin accounts cannot sign in this way: control of the mailbox alone must not grant admin.
 */
@Service
@Slf4j
public class EmailLoginService {

    private static final String KEY_PREFIX = "email-login:";
    static final Duration TTL = Duration.ofMinutes(10);
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    /**
     * Codes per email per day. Each code allows 5 guesses, so without this an attacker could request
     * a code every minute and make ~7,200 guesses a day at one account; with it, at most 50.
     */
    static final int MAX_CODES_PER_DAY = 10;

    /** Stored in Redis until the code is used or expires. */
    public record Pending(String code, String name, String phone) {}

    private final RedissonClient redisson;
    private final ObjectMapper objectMapper;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final CodeAttemptLimiter attempts;
    private final SecureRandom random = new SecureRandom();

    public EmailLoginService(RedissonClient redisson, ObjectMapper objectMapper, UserRepository userRepository,
                             PasswordEncoder passwordEncoder, EmailService emailService) {
        this.redisson = redisson;
        this.objectMapper = objectMapper;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.attempts = new CodeAttemptLimiter(redisson, "email-login-attempts:");
    }

    /** Emails a sign-in code. Silently does nothing for admin accounts or during the resend cooldown. */
    public void start(String email, String name, String phone) {
        String normalized = normalize(email);
        boolean admin = userRepository.findByEmail(normalized).map(u -> u.getRole() == Role.ADMIN).orElse(false);
        if (admin) {
            log.info("Email-code sign-in refused for an admin account");
            return;
        }
        RBucket<String> bucket = redisson.getBucket(KEY_PREFIX + normalized);
        long remainingMs = bucket.remainTimeToLive();
        if (remainingMs > 0 && TTL.toMillis() - remainingMs < RESEND_COOLDOWN.toMillis()) {
            return;   // a code was sent less than a minute ago
        }
        org.redisson.api.RAtomicLong daily = redisson.getAtomicLong("email-login-daily:" + normalized);
        long sentToday = daily.incrementAndGet();
        if (sentToday == 1) {
            daily.expire(Duration.ofHours(24));
        }
        if (sentToday > MAX_CODES_PER_DAY) {
            log.warn("Daily sign-in code limit reached for an email address");
            return;   // same silent 204 as every other case
        }
        String code = String.valueOf(100000 + random.nextInt(900000));
        Pending pending = new Pending(code, clean(name, 120), clean(phone, 20));
        bucket.set(objectMapper.writeValueAsString(pending), TTL);
        attempts.reset(normalized);
        emailService.sendLoginCode(normalized, code);
    }

    /** Checks the code and returns the signed-in user, creating the account on first use. */
    @Transactional
    public UserDto.Response verify(String email, String code) {
        String normalized = normalize(email);
        RBucket<String> bucket = redisson.getBucket(KEY_PREFIX + normalized);
        String json = bucket.get();
        if (json == null) {
            throw new IllegalArgumentException("That code has expired. Request a new one.");
        }
        if (!attempts.tryConsume(normalized, TTL)) {
            bucket.delete();
            attempts.reset(normalized);
            throw new IllegalArgumentException("Too many wrong codes. Request a new one.");
        }
        Pending pending = objectMapper.readValue(json, Pending.class);
        if (!CodeAttemptLimiter.constantTimeEquals(pending.code(), code)) {
            throw new IllegalArgumentException("That code isn't right. Check the latest email and try again.");
        }
        bucket.delete();
        attempts.reset(normalized);

        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user != null) {
            if (user.getRole() == Role.ADMIN) {
                throw new IllegalArgumentException("Admins sign in with their password");
            }
            if (!user.isEmailVerified()) {
                user.setEmailVerified(true);   // the code just proved they own this inbox
                user = userRepository.save(user);
            }
            return UserDto.Response.from(user);
        }
        User created = userRepository.save(User.builder()
                .name(pending.name() != null ? pending.name() : nameFromEmail(normalized))
                .email(normalized)
                .phone(pending.phone() != null ? pending.phone() : "")
                // No password: they sign in with email codes (or set one later via "forgot password").
                .password(passwordEncoder.encode(UUID.randomUUID().toString()))
                .role(Role.USER)
                .emailVerified(true)
                .build());
        log.info("Account created by email-code sign-in: user {}", created.getId());
        return UserDto.Response.from(created);
    }

    static String nameFromEmail(String email) {
        String local = email.substring(0, email.indexOf('@')).replaceAll("[._+-]+", " ").trim();
        return local.isEmpty() ? "Guest" : Character.toUpperCase(local.charAt(0)) + local.substring(1);
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
