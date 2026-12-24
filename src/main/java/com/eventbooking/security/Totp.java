package com.eventbooking.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Time-based one-time codes (RFC 6238), as shown by Google Authenticator, Microsoft Authenticator,
 * Authy and every other authenticator app: HMAC-SHA1, 30-second steps, 6 digits.
 */
public final class Totp {

    static final int STEP_SECONDS = 30;
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Totp() {}

    /**
     * The time step the code belongs to, accepting one step of clock drift either way, or empty if
     * the code is wrong. Callers remember used steps so a code can't be replayed.
     */
    public static OptionalLong matchingStep(String base32Secret, String code, long epochSeconds) {
        if (code == null || !code.trim().matches("\\d{6}")) {
            return OptionalLong.empty();
        }
        byte[] key = decodeBase32(base32Secret);
        byte[] submitted = code.trim().getBytes();
        long now = epochSeconds / STEP_SECONDS;
        for (long step = now - 1; step <= now + 1; step++) {
            if (MessageDigest.isEqual(codeAt(key, step).getBytes(), submitted)) {
                return OptionalLong.of(step);
            }
        }
        return OptionalLong.empty();
    }

    /** The code an authenticator app shows at this moment (used by tests). */
    public static String codeFor(String base32Secret, long epochSeconds) {
        return codeAt(decodeBase32(base32Secret), epochSeconds / STEP_SECONDS);
    }

    static String codeAt(byte[] key, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
            return String.format("%06d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1 unavailable", e);
        }
    }

    /** Decodes base32 (A-Z, 2-7), ignoring spaces, dashes, padding and case. */
    public static byte[] decodeBase32(String value) {
        String clean = value.toUpperCase(Locale.ROOT).replaceAll("[\\s=-]", "");
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Empty base32 secret");
        }
        ByteBuffer out = ByteBuffer.allocate(clean.length() * 5 / 8);
        int buffer = 0;
        int bits = 0;
        for (char c : clean.toCharArray()) {
            int v = BASE32.indexOf(c);
            if (v < 0) {
                throw new IllegalArgumentException("Not a base32 secret");
            }
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out.put((byte) (buffer >> (bits - 8)));
                bits -= 8;
            }
        }
        return java.util.Arrays.copyOf(out.array(), out.position());
    }
}
