package com.eventbooking.controller;

import com.eventbooking.config.TokenStateValidator;
import com.eventbooking.dto.UserDto;
import com.eventbooking.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private static final String GOOGLE_JWKS_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> GOOGLE_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final JwtEncoder jwtEncoder;
    private final com.eventbooking.service.EmailLoginService emailLoginService;
    private final com.eventbooking.service.LoginGuard loginGuard;

    @Value("${app.jwt.expiration-minutes:120}")
    private long expirationMinutes;

    @Value("${app.google.client-id:}")
    private String googleClientId;

    private volatile JwtDecoder googleIdTokenDecoder;

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        String email = request.email().trim().toLowerCase();
        loginGuard.checkNotLocked(email);
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (org.springframework.security.core.AuthenticationException e) {
            loginGuard.recordFailure(email);
            throw e;
        }
        userService.requireVerified(authentication.getName());
        UserDto.Response user = userService.getByEmail(authentication.getName());
        loginGuard.requireSecondFactor(user, request.totp());
        loginGuard.recordSuccess(email);
        return issueToken(user);
    }

    @PostMapping("/verify-otp")
    public LoginResponse verifyOtp(@Valid @RequestBody UserDto.VerifyOtpRequest request) {
        UserDto.Response user = userService.verifyOtp(request.getEmail(), request.getOtp());
        return issueToken(user);
    }

    @PostMapping("/resend-otp")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void resendOtp(@Valid @RequestBody UserDto.ResendOtpRequest request) {
        userService.resendOtp(request.getEmail());
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void forgotPassword(@Valid @RequestBody UserDto.ForgotPasswordRequest request) {
        // Always 204 regardless of whether the email is registered — the
        // service layer is the one deciding, silently, whether to actually
        // send anything. Do not add a response body or a different status
        // here for "email not found"; that would defeat the point.
        userService.forgotPassword(request.getEmail());
    }

    @PostMapping("/reset-password")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody UserDto.ResetPasswordRequest request) {
        userService.resetPassword(request.getEmail(), request.getOtp(), request.getNewPassword());
    }

    @PostMapping("/google")
    public LoginResponse google(@Valid @RequestBody GoogleLoginRequest request) {
        if (googleClientId == null || googleClientId.isBlank()) {
            throw new IllegalStateException("Google sign-in is not configured on this server");
        }
        Jwt googleToken;
        try {
            googleToken = googleIdTokenDecoder().decode(request.credential());
        } catch (JwtException ex) {
            throw new BadCredentialsException("Invalid Google sign-in token");
        }
        String email = googleToken.getClaimAsString("email");
        Boolean emailVerified = googleToken.getClaimAsBoolean("email_verified");
        String name = googleToken.getClaimAsString("name");
        if (email == null || !Boolean.TRUE.equals(emailVerified)) {
            throw new BadCredentialsException("Google account email is not verified");
        }
        UserDto.Response user = userService.findOrCreateOAuthUser(email, (name != null && !name.isBlank()) ? name : email);
        if (user.getRole() == com.eventbooking.entity.Role.ADMIN) {
            // A Google account alone must not grant admin: admins use their password (and code).
            throw new IllegalStateException("Admins sign in with their password");
        }
        return issueToken(user);
    }

    /** Passwordless sign-in, step 1: always 204, so it never reveals whether the email has an account. */
    @PostMapping("/email-code")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void emailCode(@Valid @RequestBody com.eventbooking.dto.EmailCodeDto.StartRequest request) {
        emailLoginService.start(request.email(), request.name(), request.phone());
    }

    /** Passwordless sign-in, step 2: the code from the email; creates the account on first use. */
    @PostMapping("/email-code/verify")
    public LoginResponse emailCodeVerify(@Valid @RequestBody com.eventbooking.dto.EmailCodeDto.VerifyRequest request) {
        return issueToken(emailLoginService.verify(request.email(), request.code()));
    }

    /** Upgrades the caller to ORGANIZER and returns a fresh token carrying the new role. */
    @PostMapping("/become-organizer")
    public LoginResponse becomeOrganizer(Authentication authentication) {
        return issueToken(userService.becomeOrganizer(authentication.getName()));
    }

    @GetMapping("/me")
    public UserDto.Response me(Authentication authentication) {
        return userService.getByEmail(authentication.getName());
    }

    private LoginResponse issueToken(UserDto.Response user) {
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(expirationMinutes, ChronoUnit.MINUTES);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("eventbooking")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .subject(user.getEmail())
                .claim("roles", List.of(user.getRole().name()))
                .claim("userId", user.getId())
                .claim(TokenStateValidator.TOKEN_VERSION_CLAIM, user.getTokenVersion())
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
        return new LoginResponse(token, "Bearer", expiresAt, user);
    }


    private JwtDecoder googleIdTokenDecoder() {
        JwtDecoder decoder = googleIdTokenDecoder;
        if (decoder == null) {
            synchronized (this) {
                decoder = googleIdTokenDecoder;
                if (decoder == null) {
                    NimbusJwtDecoder nimbusDecoder = NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWKS_URI).build();
                    OAuth2TokenValidator<Jwt> googleValidator = token -> {
                        String issuer = token.getIssuer() != null ? token.getIssuer().toString() : "";
                        boolean issuerOk = GOOGLE_ISSUERS.contains(issuer);
                        boolean audienceOk = token.getAudience() != null && token.getAudience().contains(googleClientId);
                        if (issuerOk && audienceOk) {
                            return OAuth2TokenValidatorResult.success();
                        }
                        return OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "Google ID token issuer/audience mismatch", null));
                    };
                    nimbusDecoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                            JwtValidators.createDefault(), googleValidator));
                    decoder = nimbusDecoder;
                    googleIdTokenDecoder = decoder;
                }
            }
        }
        return decoder;
    }

    /** {@code totp} is only needed for an admin account with two-step sign-in turned on. */
    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password, String totp) {}
    public record GoogleLoginRequest(@NotBlank String credential) {}
    public record LoginResponse(String token, String tokenType, Instant expiresAt, UserDto.Response user) {}
}