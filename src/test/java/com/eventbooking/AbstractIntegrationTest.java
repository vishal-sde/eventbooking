package com.eventbooking;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;

@SpringBootTest
public abstract class AbstractIntegrationTest {

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");
    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        MYSQL.start();
        REDIS.start();
        // No stop(): Testcontainers cleans them up when the test JVM exits.
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("app.jwt.secret", () -> "test-secret-test-secret-test-secret-32chars");
        r.add("app.admin.email", () -> "admin@test.invalid");
        r.add("app.admin.password", () -> "test-admin-password");
        // Tests call reconciliation directly; the scheduled run would race with their assertions.
        r.add("app.payments.reconcile.initial-delay-ms", () -> "86400000");
        // The app defaults to "disabled"; integration tests pay through the in-process fake provider.
        r.add("app.payments.provider", () -> "fake");
        // A fixed test-only key (base64 of 32 bytes) for encrypting payout details.
        r.add("app.security.data-encryption-key", () -> "dGVzdC1vbmx5LWtleS1mb3ItcGF5b3V0LWRldGFpbHM=");
    }
}