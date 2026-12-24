package com.eventbooking.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;


@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final int loginCapacity;
    private final int loginWindowSeconds;
    private final int signupCapacity;
    private final int signupWindowSeconds;
    private final int trustedProxyHops;
    private final int emailCodeCapacity;
    private final int emailCodeWindowSeconds;
    private final int codeVerifyCapacity;
    private final int codeVerifyWindowSeconds;


    /**
     * @param trustedProxyHops how many reverse proxies sit in front of the app and append to
     *                         X-Forwarded-For (Railway/Render/a load balancer = 1). 0 means clients
     *                         connect directly and the header is ignored entirely.
     */
    public RateLimitFilter(RedissonClient redissonClient, ObjectMapper objectMapper,
                           int loginCapacity, int loginWindowSeconds,
                           int signupCapacity, int signupWindowSeconds,
                           int trustedProxyHops) {
        this(redissonClient, objectMapper, loginCapacity, loginWindowSeconds, signupCapacity, signupWindowSeconds,
                trustedProxyHops, 60, 3600, 30, 60);
    }

    /**
     * Email-code sign-in gets its own, looser per-IP limits: at a college or office event everyone
     * shares one WiFi address, and the real guard against guessing is the per-email cap in
     * EmailLoginService. The per-IP limit only stops one machine spraying codes at many inboxes.
     */
    public RateLimitFilter(RedissonClient redissonClient, ObjectMapper objectMapper,
                           int loginCapacity, int loginWindowSeconds,
                           int signupCapacity, int signupWindowSeconds,
                           int trustedProxyHops,
                           int emailCodeCapacity, int emailCodeWindowSeconds,
                           int codeVerifyCapacity, int codeVerifyWindowSeconds) {
        this.emailCodeCapacity = emailCodeCapacity;
        this.emailCodeWindowSeconds = emailCodeWindowSeconds;
        this.codeVerifyCapacity = codeVerifyCapacity;
        this.codeVerifyWindowSeconds = codeVerifyWindowSeconds;
        this.redissonClient = redissonClient;
        this.objectMapper = objectMapper;
        this.loginCapacity = loginCapacity;
        this.loginWindowSeconds = loginWindowSeconds;
        this.signupCapacity = signupCapacity;
        this.signupWindowSeconds = signupWindowSeconds;
        if (trustedProxyHops < 0) {
            throw new IllegalArgumentException("app.rate-limit.trusted-proxy-hops must be >= 0");
        }
        this.trustedProxyHops = trustedProxyHops;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        RateLimitRule rule = ruleFor(request);
        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = clientIp(request);
        String counterKey = "rate-limit:count:" + rule.name() + ":" + clientIp;
        RAtomicLong counter = redissonClient.getAtomicLong(counterKey);

        long count = counter.incrementAndGet();
        if (count == 1) {
            // Only the request that starts a new window sets the TTL — this is
            // what makes it a *fixed window* (the window resets `windowSeconds`
            // after the first request in it, not after each individual one).
            counter.expire(rule.windowSeconds(), TimeUnit.SECONDS);
        }

        if (count <= rule.capacity()) {
            filterChain.doFilter(request, response);
            return;
        }

        log.warn("Rate limit exceeded: rule={} ip={} path={} count={}",
                rule.name(), clientIp, request.getRequestURI(), count);
        writeTooManyRequests(response, request);
    }

    private RateLimitRule ruleFor(HttpServletRequest request) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if ("POST".equalsIgnoreCase(method) && (path.equals("/api/auth/login") || path.equals("/api/auth/google"))) {
            return new RateLimitRule("login", loginCapacity, loginWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/users")) {
            return new RateLimitRule("signup", signupCapacity, signupWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/email-code")) {
            return new RateLimitRule("email-code", emailCodeCapacity, emailCodeWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/email-code/verify")) {
            return new RateLimitRule("email-code-verify", codeVerifyCapacity, codeVerifyWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/verify-otp")) {
            return new RateLimitRule("verify-otp", loginCapacity, loginWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/resend-otp")) {
            return new RateLimitRule("otp-resend", signupCapacity, signupWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/forgot-password")) {
            return new RateLimitRule("forgot-password", signupCapacity, signupWindowSeconds);
        }
        if ("POST".equalsIgnoreCase(method) && path.equals("/api/auth/reset-password")) {
            return new RateLimitRule("reset-password", loginCapacity, loginWindowSeconds);
        }
        return null;
    }


    /**
     * X-Forwarded-For is client-controlled: anyone can send "X-Forwarded-For: 1.2.3.4", and every
     * proxy APPENDS the address it received the request from. So only the right-most N entries
     * (N = proxies we run) are trustworthy, and the client is the N-th entry from the right.
     * Taking the left-most entry, as this filter used to, let a client pick its own rate-limit
     * bucket on every request and bypass the limit completely.
     */
    String clientIp(HttpServletRequest request) {
        if (trustedProxyHops == 0) {
            return request.getRemoteAddr();
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) {
            return request.getRemoteAddr();
        }
        String[] hops = forwardedFor.split(",");
        int index = hops.length - trustedProxyHops;
        // Fewer entries than proxies: the request did not pass through the whole chain; the
        // left-most entry is the furthest address any trusted proxy vouched for.
        String candidate = hops[Math.max(index, 0)].trim();
        return candidate.isEmpty() ? request.getRemoteAddr() : candidate;
    }

    private void writeTooManyRequests(HttpServletResponse response, HttpServletRequest request) throws IOException {
        response.setStatus(429);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now().toString());
        body.put("status", 429);
        body.put("error", "Too Many Requests");
        body.put("message", "Too many attempts. Please wait and try again.");
        body.put("path", request.getRequestURI());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private record RateLimitRule(String name, int capacity, int windowSeconds) {}
}