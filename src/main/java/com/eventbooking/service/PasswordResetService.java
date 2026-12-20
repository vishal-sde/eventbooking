package com.eventbooking.service;

import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;


@Service
public class PasswordResetService {

    private static final String KEY_PREFIX = "password-reset:";
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);

    private final RedissonClient redissonClient;
    private final CodeAttemptLimiter attempts;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
        this.attempts = new CodeAttemptLimiter(redissonClient, "password-reset-attempts:");
    }

    public String generate(String email) {
        String normalized = normalize(email);
        String code = String.valueOf(100000 + random.nextInt(900000));
        redissonClient.<String>getBucket(KEY_PREFIX + normalized).set(code, TTL);
        attempts.reset(normalized);
        return code;
    }

    /**
     * At most {@link CodeAttemptLimiter#MAX_ATTEMPTS} guesses per issued code; after that the
     * code is destroyed, so brute-forcing the 6-digit space is not possible.
     */
    public boolean verify(String email, String submittedCode) {
        String normalized = normalize(email);
        RBucket<String> bucket = redissonClient.getBucket(KEY_PREFIX + normalized);
        String stored = bucket.get();
        if (stored == null) {
            return false;
        }
        if (!attempts.tryConsume(normalized, TTL)) {
            bucket.delete();
            attempts.reset(normalized);
            return false;
        }
        if (!CodeAttemptLimiter.constantTimeEquals(stored, submittedCode)) {
            return false;
        }
        bucket.delete();
        attempts.reset(normalized);
        return true;
    }

    public boolean canResend(String email) {
        RBucket<String> bucket = redissonClient.getBucket(KEY_PREFIX + normalize(email));
        long remainingMs = bucket.remainTimeToLive();
        if (remainingMs < 0) {
            return true;
        }
        long elapsed = TTL.toMillis() - remainingMs;
        return elapsed >= RESEND_COOLDOWN.toMillis();
    }

    private String normalize(String email) {
        return email.trim().toLowerCase();
    }
}