package com.eventbooking.security;

import org.junit.jupiter.api.Test;

import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** RFC 6238 appendix B test vectors (SHA-1 secret "12345678901234567890"), last 6 digits. */
class TotpTest {

    static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void matchesTheRfcVectors() {
        assertThat(Totp.matchingStep(SECRET, "287082", 59)).hasValue(1);
        assertThat(Totp.matchingStep(SECRET, "081804", 1111111109)).hasValue(1111111109 / 30);
        assertThat(Totp.matchingStep(SECRET, "050471", 1111111111)).hasValue(1111111111 / 30);
    }

    @Test
    void acceptsOneStepOfClockDriftButNotMore() {
        long t = 1111111109;   // code 081804 belongs to this step
        assertThat(Totp.matchingStep(SECRET, "081804", t + 30)).isPresent();
        assertThat(Totp.matchingStep(SECRET, "081804", t + 90)).isEqualTo(OptionalLong.empty());
    }

    @Test
    void rejectsWrongOrMalformedCodes() {
        assertThat(Totp.matchingStep(SECRET, "000000", 59)).isEmpty();
        assertThat(Totp.matchingStep(SECRET, "28708", 59)).isEmpty();
        assertThat(Totp.matchingStep(SECRET, "abcdef", 59)).isEmpty();
        assertThat(Totp.matchingStep(SECRET, null, 59)).isEmpty();
    }

    @Test
    void base32IgnoresSpacesAndCase() {
        assertThat(Totp.decodeBase32("gezd gnbv gy3t qojq gezd gnbv gy3t qojq"))
                .isEqualTo("12345678901234567890".getBytes());
        assertThatThrownBy(() -> Totp.decodeBase32("not base32!")).isInstanceOf(IllegalArgumentException.class);
    }
}
