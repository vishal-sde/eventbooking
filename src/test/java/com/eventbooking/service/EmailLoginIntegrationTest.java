package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.UserDto;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Passwordless sign-in against real Redis and MySQL. */
class EmailLoginIntegrationTest extends AbstractIntegrationTest {

    @Autowired private EmailLoginService emailLogin;
    @Autowired private UserRepository userRepository;
    @Autowired private RedissonClient redisson;
    @Autowired private ObjectMapper objectMapper;

    private final List<String> emails = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (String email : emails) {
            userRepository.findByEmail(email).ifPresent(userRepository::delete);
            redisson.getBucket("email-login:" + email).delete();
            redisson.getAtomicLong("email-login-attempts:" + email).delete();
            redisson.getAtomicLong("email-login-daily:" + email).delete();
        }
    }

    private String email(String prefix) {
        String email = prefix + System.nanoTime() + "@example.com";
        emails.add(email);
        return email;
    }

    /** The code that would have been emailed (mail is disabled in tests). */
    private String issuedCode(String email) {
        String json = redisson.<String>getBucket("email-login:" + email).get();
        return json == null ? null : objectMapper.readValue(json, EmailLoginService.Pending.class).code();
    }

    private User saveUser(String email, Role role, boolean verified) {
        return userRepository.save(User.builder().name("Existing Name").email(email).phone("9000000001")
                .password("not-used").role(role).emailVerified(verified).build());
    }

    @Test
    void atMostTenCodesPerEmailPerDay() {
        String email = email("daily");
        for (int i = 0; i < EmailLoginService.MAX_CODES_PER_DAY; i++) {
            redisson.getBucket("email-login:" + email).delete();   // skip the one-minute cooldown
            emailLogin.start(email, null, null);
            assertThat(issuedCode(email)).as("code %d", i + 1).isNotNull();
        }
        redisson.getBucket("email-login:" + email).delete();
        emailLogin.start(email, null, null);
        // Silently refused: still 204 to the caller, but no new code exists.
        assertThat(issuedCode(email)).isNull();
    }

    @Test
    void firstSignInCreatesAVerifiedAccountAndTheCodeWorksOnce() {
        String email = email("new");
        emailLogin.start(email, "  Asha Rao ", "9876543210");
        String code = issuedCode(email);

        UserDto.Response user = emailLogin.verify(email, code);

        assertThat(user.getName()).isEqualTo("Asha Rao");
        assertThat(user.getRole()).isEqualTo(Role.USER);
        User stored = userRepository.findByEmail(email).orElseThrow();
        assertThat(stored.getPhone()).isEqualTo("9876543210");
        assertThat(stored.isEmailVerified()).isTrue();
        assertThatThrownBy(() -> emailLogin.verify(email, code))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expired");
    }

    @Test
    void existingAccountSignsInWithoutChangingTheProfile() {
        String email = email("existing");
        saveUser(email, Role.ORGANIZER, false);
        emailLogin.start(email, "Someone Else", "9111111111");

        UserDto.Response user = emailLogin.verify(email, issuedCode(email));

        assertThat(user.getName()).isEqualTo("Existing Name");
        assertThat(user.getRole()).isEqualTo(Role.ORGANIZER);
        User stored = userRepository.findByEmail(email).orElseThrow();
        assertThat(stored.getPhone()).isEqualTo("9000000001");
        assertThat(stored.isEmailVerified()).isTrue();   // the code proved they own the inbox
    }

    @Test
    void wrongGuessesAreCappedThenEvenTheRightCodeFails() {
        String email = email("brute");
        emailLogin.start(email, null, null);
        String code = issuedCode(email);
        String wrong = code.equals("111111") ? "222222" : "111111";

        for (int i = 0; i < CodeAttemptLimiter.MAX_ATTEMPTS; i++) {
            assertThatThrownBy(() -> emailLogin.verify(email, wrong)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> emailLogin.verify(email, code)).isInstanceOf(IllegalArgumentException.class);
        assertThat(userRepository.findByEmail(email)).isEmpty();
    }

    @Test
    void adminsNeverGetACode() {
        String email = email("admin");
        saveUser(email, Role.ADMIN, true);

        emailLogin.start(email, null, null);

        assertThat(issuedCode(email)).isNull();
        assertThatThrownBy(() -> emailLogin.verify(email, "123456")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void askingAgainWithinAMinuteKeepsTheSameCode() {
        String email = email("resend");
        emailLogin.start(email, null, null);
        String first = issuedCode(email);

        emailLogin.start(email, null, null);

        assertThat(issuedCode(email)).isEqualTo(first);
    }

    @Test
    void accountWithoutANameGetsOneFromTheEmail() {
        String email = email("priya.sharma");
        emailLogin.start(email, null, null);

        UserDto.Response user = emailLogin.verify(email, issuedCode(email));

        assertThat(user.getName()).startsWith("Priya sharma");
        assertThat(EmailLoginService.nameFromEmail("a.b@example.com")).isEqualTo("A b");
    }
}
