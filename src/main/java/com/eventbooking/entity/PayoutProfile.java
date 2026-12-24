package com.eventbooking.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Where an organizer gets paid. Sensitive values are stored encrypted, with masked copies for display. */
@Entity
@Table(name = "organizer_payout_profiles")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PayoutProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Column(name = "legal_name", nullable = false, length = 120)
    private String legalName;

    @Column(name = "pan_encrypted", nullable = false, length = 255)
    private String panEncrypted;

    @Column(name = "pan_masked", nullable = false, length = 16)
    private String panMasked;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PayoutMethod method;

    @Column(name = "account_holder", length = 120)
    private String accountHolder;

    @Column(name = "account_encrypted", length = 255)
    private String accountEncrypted;

    @Column(name = "account_masked", length = 32)
    private String accountMasked;

    @Column(length = 11)
    private String ifsc;

    @Column(name = "upi_encrypted", length = 512)
    private String upiEncrypted;

    @Column(name = "upi_masked", length = 64)
    private String upiMasked;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PayoutProfileStatus status;

    @Column(name = "rejection_reason", length = 255)
    private String rejectionReason;

    @Column(name = "submitted_at", nullable = false)
    private LocalDateTime submittedAt;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "reviewed_by")
    private Long reviewedBy;

    /** What a payout goes to, safe to show: "HDFC0001234 ····6789" or "ra····@okhdfc". */
    public String destinationMasked() {
        return method == PayoutMethod.BANK ? ifsc + " " + accountMasked : upiMasked;
    }
}
