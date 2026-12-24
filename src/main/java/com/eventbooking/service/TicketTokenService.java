package com.eventbooking.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Signs and verifies the token printed in a ticket's QR code: {@code EVT1.<bookingRef>.<signature>}.
 * Without the signature anyone could turn a booking reference (or a guessed one) into a QR code.
 * The token proves which booking it is; whether that booking may enter is decided at check-in.
 */
@Service
public class TicketTokenService {

    static final String PREFIX = "EVT1";
    private static final int SIGNATURE_BYTES = 16;   // 128 bits: plenty, and keeps the QR small
    private static final Pattern REF = Pattern.compile("^[A-Za-z0-9-]{3,64}$");
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DECODE = Base64.getUrlDecoder();

    private final SecretKeySpec key;

    public TicketTokenService(@Value("${app.tickets.secret:}") String ticketSecret,
                              @Value("${app.jwt.secret}") String jwtSecret) {
        byte[] material;
        if (ticketSecret != null && !ticketSecret.isBlank()) {
            if (ticketSecret.length() < 32) {
                throw new IllegalStateException("TICKET_SECRET must be at least 32 characters");
            }
            material = ticketSecret.getBytes(StandardCharsets.UTF_8);
        } else {
            // No separate secret configured: derive one from the JWT secret so it is never the
            // same key. Note that rotating JWT_SECRET then also invalidates issued tickets.
            material = hmac(new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
                    "evently-ticket-key-v1");
        }
        this.key = new SecretKeySpec(material, "HmacSHA256");
    }

    public String issue(String bookingRef) {
        if (bookingRef == null || !REF.matcher(bookingRef).matches()) {
            throw new IllegalArgumentException("Unexpected booking reference format");
        }
        return PREFIX + "." + bookingRef + "." + B64.encodeToString(signature(bookingRef));
    }

    /** The booking reference inside a genuine token, or empty for anything forged or malformed. */
    public Optional<String> verify(String token) {
        if (token == null || token.length() > 200) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3 || !PREFIX.equals(parts[0]) || !REF.matcher(parts[1]).matches()) {
            return Optional.empty();
        }
        byte[] given;
        try {
            given = B64_DECODE.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return MessageDigest.isEqual(signature(parts[1]), given) ? Optional.of(parts[1]) : Optional.empty();
    }

    private byte[] signature(String bookingRef) {
        return Arrays.copyOf(hmac(key, PREFIX + ":" + bookingRef), SIGNATURE_BYTES);
    }

    private static byte[] hmac(SecretKeySpec key, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
