package com.eventbooking.security;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SensitiveDataCipherTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private final SensitiveDataCipher cipher = new SensitiveDataCipher(KEY);

    @Test
    void roundTripsAndNeverRepeatsCiphertext() {
        String a = cipher.encrypt("123456789012");
        String b = cipher.encrypt("123456789012");
        assertThat(a).startsWith("v1:").doesNotContain("123456789012").isNotEqualTo(b);
        assertThat(cipher.decrypt(a)).isEqualTo("123456789012");
        assertThat(cipher.decrypt(b)).isEqualTo("123456789012");
    }

    @Test
    void detectsTampering() {
        String token = cipher.encrypt("ABCDE1234F");
        byte[] raw = Base64.getDecoder().decode(token.substring(3));
        raw[raw.length - 1] ^= 1;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(raw);
        assertThatThrownBy(() -> cipher.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void wrongKeyCannotRead() {
        byte[] other = new byte[32];
        other[0] = 7;
        SensitiveDataCipher stranger = new SensitiveDataCipher(Base64.getEncoder().encodeToString(other));
        String token = cipher.encrypt("secret");
        assertThatThrownBy(() -> stranger.decrypt(token)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesToWorkWithoutAKey() {
        SensitiveDataCipher none = new SensitiveDataCipher("");
        assertThat(none.isConfigured()).isFalse();
        assertThatThrownBy(() -> none.encrypt("x")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsAShortKey() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new SensitiveDataCipher(shortKey)).isInstanceOf(IllegalStateException.class);
    }
}
