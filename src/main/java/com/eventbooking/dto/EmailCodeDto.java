package com.eventbooking.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Passwordless sign-in: an emailed 6-digit code that logs in, or creates the account first time. */
public class EmailCodeDto {

    /**
     * Name and phone are only used if this email has no account yet; an existing profile is never
     * changed by them. Both are optional so the same call works from the plain login screen.
     */
    public record StartRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 120) String name,
            @Pattern(regexp = "^$|^[+]?[0-9]{10,15}$", message = "Phone must be 10 to 15 digits") String phone) {}

    public record VerifyRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "The code is 6 digits") String code) {}
}
