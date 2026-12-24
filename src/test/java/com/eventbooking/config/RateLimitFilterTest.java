package com.eventbooking.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("RateLimitFilter client IP resolution")
class RateLimitFilterTest {

    private static RateLimitFilter filter(int hops) {
        return new RateLimitFilter(null, null, 5, 60, 10, 3600, hops);
    }

    private static MockHttpServletRequest request(String remote, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr(remote);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    @Test
    @DisplayName("with no trusted proxy, a spoofed X-Forwarded-For is ignored")
    void ignoresHeaderWithoutProxy() {
        assertThat(filter(0).clientIp(request("203.0.113.7", "1.2.3.4")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("behind one proxy, the entry the proxy appended is used, not the client-supplied one")
    void usesRightMostEntryBehindOneProxy() {
        // Client sent "X-Forwarded-For: 1.2.3.4"; the proxy appended the real peer 203.0.113.7.
        assertThat(filter(1).clientIp(request("10.0.0.2", "1.2.3.4, 203.0.113.7")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("rotating the spoofed part does not change the bucket")
    void spoofingDoesNotChangeBucket() {
        RateLimitFilter filter = filter(1);
        String a = filter.clientIp(request("10.0.0.2", "9.9.9.1, 203.0.113.7"));
        String b = filter.clientIp(request("10.0.0.2", "9.9.9.2, 203.0.113.7"));
        assertThat(a).isEqualTo(b).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("behind two proxies, the second entry from the right is the client")
    void twoProxies() {
        assertThat(filter(2).clientIp(request("10.0.0.3", "1.2.3.4, 203.0.113.7, 10.0.0.2")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("falls back to the peer address when the header is missing")
    void missingHeader() {
        assertThat(filter(1).clientIp(request("10.0.0.2", null))).isEqualTo("10.0.0.2");
    }

    @Test
    @DisplayName("rejects a negative hop count at startup")
    void negativeHops() {
        assertThatThrownBy(() -> filter(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("every path with a rule is actually routed through the filter")
    void allRuledPathsAreRegistered() {
        var registration = new RateLimitConfig().rateLimitFilterRegistration(null, null);
        assertThat(registration.getUrlPatterns()).contains(
                "/api/auth/login", "/api/auth/google", "/api/auth/email-code", "/api/auth/email-code/verify",
                "/api/auth/forgot-password", "/api/auth/reset-password", "/api/users");
    }
}
