package com.eventbooking.dto;

import com.eventbooking.entity.CertificateMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public class CertificateDto {

    private CertificateDto() {
    }

    /** One certificate an attendee can download. kind is "participation" or "award". */
    public record Item(String kind, String title, String code, String fileName) {
    }

    /** Organizer: turn certificates on or off, any time (also after the event). */
    public record Settings(
            @NotNull(message = "Choose who gets a certificate") CertificateMode mode,
            @Size(max = 120, message = "Keep the signatory under 120 characters") String signatory) {
    }

    /** Organizer: give an attendee an award, e.g. "First place – Paper presentation". */
    public record AwardRequest(
            @NotBlank(message = "Pick who gets the award")
            @Size(max = 40) String bookingRef,
            @NotBlank(message = "Write the award, e.g. First place – Paper presentation")
            @Size(min = 2, max = 120, message = "Keep the award between 2 and 120 characters") String title) {
    }

    public record Award(Long id, String bookingRef, String attendeeName, String title, String code,
                        LocalDateTime createdAt) {
    }

    /**
     * The organizer's certificates screen. eligible: how many participation certificates there
     * are (or will be once the event starts, if nothing changes).
     */
    public record Overview(CertificateMode mode, String signatory, boolean eventStarted, int eligible,
                           int confirmed, int checkedIn, List<Award> awards) {
    }

    /** What the public verify page shows. */
    public record Verification(String kind, String title, String recipientName, String eventName,
                               LocalDateTime eventDate, String venue, String city, String hostName,
                               String code, Long eventId, boolean eventPublic) {
    }
}
