package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs against real Redis: the attempt cap is the defence against brute-forcing 6-digit codes. */
@DisplayName("6-digit code brute-force protection (real Redis)")
class VerificationCodeAttemptLimitIntegrationTest extends AbstractIntegrationTest {

    @Autowired private PasswordResetService passwordResetService;
    @Autowired private OtpService otpService;

    private static String wrong(String code) {
        return code.equals("999999") ? "100000" : "999999";
    }

    @Test
    @DisplayName("reset code: the correct code still works after a few wrong guesses")
    void resetCodeWorksWithinBudget() {
        String email = "within-budget@example.com";
        String code = passwordResetService.generate(email);
        for (int i = 0; i < CodeAttemptLimiter.MAX_ATTEMPTS - 1; i++) {
            assertThat(passwordResetService.verify(email, wrong(code))).isFalse();
        }
        assertThat(passwordResetService.verify(email, code)).isTrue();
        assertThat(passwordResetService.verify(email, code)).as("single use").isFalse();
    }

    @Test
    @DisplayName("reset code: after the attempt budget is spent even the correct code is refused")
    void resetCodeBurnedAfterBudget() {
        String email = "brute-force@example.com";
        String code = passwordResetService.generate(email);
        for (int i = 0; i < CodeAttemptLimiter.MAX_ATTEMPTS; i++) {
            assertThat(passwordResetService.verify(email, wrong(code))).isFalse();
        }
        assertThat(passwordResetService.verify(email, code)).isFalse();
    }

    @Test
    @DisplayName("reset code: a newly issued code gets a fresh budget")
    void newCodeResetsBudget() {
        String email = "fresh-budget@example.com";
        String first = passwordResetService.generate(email);
        for (int i = 0; i < CodeAttemptLimiter.MAX_ATTEMPTS; i++) {
            passwordResetService.verify(email, wrong(first));
        }
        String second = passwordResetService.generate(email);
        assertThat(passwordResetService.verify(email, second)).isTrue();
    }

    @Test
    @DisplayName("registration OTP: discarded after the attempt budget is spent")
    void otpBurnedAfterBudget() {
        String email = "otp-brute@example.com";
        String otp = otpService.startRegistration("Mallory", email, "9876543210", "$2a$10$hash");
        for (int i = 0; i < CodeAttemptLimiter.MAX_ATTEMPTS; i++) {
            assertThat(otpService.verify(email, wrong(otp))).isEmpty();
        }
        assertThat(otpService.verify(email, otp)).isEmpty();
        assertThat(otpService.hasPendingRegistration(email)).isFalse();
    }

    @Test
    @DisplayName("registration OTP: the correct code works within the budget")
    void otpWorksWithinBudget() {
        String email = "otp-ok@example.com";
        String otp = otpService.startRegistration("Jane", email, "9876543210", "$2a$10$hash");
        assertThat(otpService.verify(email, wrong(otp))).isEmpty();
        assertThat(otpService.verify(email, otp)).isPresent();
    }
}
