package com.eventbooking.service;

import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

/**
 * Caps guesses against a short numeric code (OTP / password-reset code) per email.
 *
 * A 6-digit code has only 900,000 values, so without a per-target cap it can be brute-forced
 * from many IPs regardless of any per-IP rate limit. Each attempt consumes a slot atomically
 * BEFORE the code is compared, so concurrent guesses cannot exceed the cap. When the cap is
 * reached the code is destroyed and the user must request a new one.
 */
final class CodeAttemptLimiter {

    static final int MAX_ATTEMPTS = 5;

    private final RedissonClient redissonClient;
    private final String prefix;

    CodeAttemptLimiter(RedissonClient redissonClient, String prefix) {
        this.redissonClient = redissonClient;
        this.prefix = prefix;
    }

    /** Consumes one attempt. Returns false when the attempt budget for this code is exhausted. */
    boolean tryConsume(String normalizedEmail, Duration ttl) {
        RAtomicLong counter = counter(normalizedEmail);
        long used = counter.incrementAndGet();
        if (used == 1) {
            counter.expire(ttl);
        }
        return used <= MAX_ATTEMPTS;
    }

    /** Called whenever a fresh code is issued or a code is used successfully. */
    void reset(String normalizedEmail) {
        counter(normalizedEmail).delete();
    }

    private RAtomicLong counter(String normalizedEmail) {
        return redissonClient.getAtomicLong(prefix + normalizedEmail);
    }

    static boolean constantTimeEquals(String expected, String submitted) {
        if (expected == null || submitted == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                submitted.getBytes(StandardCharsets.UTF_8));
    }
}
