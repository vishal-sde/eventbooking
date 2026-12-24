package com.eventbooking.dto;

import com.eventbooking.entity.PayoutMethod;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class SettlementDto {

    private SettlementDto() {}

    // ── payout profile ───────────────────────────────────────────────────────

    public record ProfileRequest(
            @NotBlank @Size(max = 120) String legalName,
            @NotBlank String pan,
            @NotNull PayoutMethod method,
            @Size(max = 120) String accountHolder,
            String accountNumber,
            String ifsc,
            String upiId) {}

    /** What the organizer (and the admin review list) sees: never the full numbers. */
    public record Profile(String legalName, String panMasked, PayoutMethod method, String accountHolder,
                          String accountMasked, String ifsc, String upiMasked, String status,
                          String rejectionReason, LocalDateTime submittedAt, LocalDateTime reviewedAt) {}

    public record ProfileReview(Long userId, String name, String email, String hostName, Profile profile) {}

    public record RejectRequest(@NotBlank @Size(max = 255) String reason) {}

    // ── organizer view ───────────────────────────────────────────────────────

    public record Totals(BigDecimal gross, BigDecimal gatewayFees, BigDecimal commission, BigDecimal net,
                         BigDecimal available, BigDecimal pending, BigDecimal inPayout, BigDecimal paidOut) {}

    public record EventLine(Long eventId, String name, LocalDateTime eventDate, String status, int paidBookings,
                            BigDecimal gross, BigDecimal gatewayFees, BigDecimal commission, BigDecimal net,
                            LocalDateTime payableFrom) {}

    public record PayoutLine(Long id, BigDecimal amount, String currency, int entryCount, String status,
                             String destinationMasked, String reference, LocalDateTime createdAt,
                             LocalDateTime paidAt) {}

    public record Summary(String currency, double commissionPercent, int holdDays, Profile profile,
                          Totals totals, List<EventLine> events, List<PayoutLine> payouts) {}

    // ── admin view ───────────────────────────────────────────────────────────

    public record Balance(Long organizerId, String name, String email, String hostName, String profileStatus,
                          double commissionPercent, boolean customCommission, BigDecimal available,
                          BigDecimal pending, BigDecimal inPayout, BigDecimal paidOut) {}

    public record CreatePayoutRequest(@Size(max = 255) String notes) {}

    public record MarkPaidRequest(@NotBlank @Size(max = 100) String reference, @Size(max = 255) String notes) {}

    /** Full bank details: admin only, to make the transfer. */
    public record Destination(String legalName, String method, String accountHolder, String accountNumber,
                              String ifsc, String upiId) {}

    public record PayoutDetail(PayoutLine payout, Long organizerId, String organizerName, String organizerEmail,
                               String notes, Destination destination) {}

    public record CommissionRequest(Double percent) {}

    public record DateRange(LocalDate from, LocalDate to) {}
}
