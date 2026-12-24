package com.eventbooking.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One line of an organizer's ledger. net = gross - gatewayFee - commission (negative on a REVERSAL). */
@Entity
@Table(name = "organizer_earnings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrganizerEarning {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organizer_id", nullable = false)
    private Long organizerId;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "booking_id", nullable = false)
    private Long bookingId;

    @Column(name = "payment_id", nullable = false)
    private Long paymentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EarningType type;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal gross;

    @Column(name = "gateway_fee", nullable = false, precision = 12, scale = 2)
    private BigDecimal gatewayFee;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal commission;

    @Column(name = "commission_bps", nullable = false)
    private Integer commissionBps;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal net;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Earliest moment this line may be paid out, fixed when it was recorded. */
    @Column(name = "payable_after", nullable = false)
    private LocalDateTime payableAfter;

    @Column(name = "payout_id")
    private Long payoutId;
}
