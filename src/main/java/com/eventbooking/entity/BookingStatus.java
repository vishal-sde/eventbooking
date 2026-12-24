package com.eventbooking.entity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum BookingStatus {
    PENDING,
    PAYMENT_PENDING,
    CONFIRMED,
    CANCELLED,
    REFUND_PENDING,
    REFUNDED,
    REFUND_FAILED,
    /** Registered for an event that needs the organizer's approval. Holds no seat. */
    APPLIED,
    /** The organizer did not approve the registration. */
    DECLINED;

    public static final Set<BookingStatus> SEAT_HOLDING = EnumSet.of(PENDING,PAYMENT_PENDING,CONFIRMED);

    /** Statuses that count as "already registered" for one person and one event. */
    public static final Set<BookingStatus> ACTIVE = EnumSet.of(PENDING, PAYMENT_PENDING, CONFIRMED, APPLIED);

    private static final Map<BookingStatus,Set<BookingStatus>> ALLOWED = new EnumMap<>(BookingStatus.class);

    static {
        ALLOWED.put(PENDING, EnumSet.of(PAYMENT_PENDING,CONFIRMED,CANCELLED));
        ALLOWED.put(PAYMENT_PENDING, EnumSet.of(PENDING, CONFIRMED, CANCELLED)); // back to PENDING = payment failed, retry
        ALLOWED.put(CONFIRMED,       EnumSet.of(CANCELLED, REFUND_PENDING));
        ALLOWED.put(REFUND_PENDING,  EnumSet.of(REFUNDED, REFUND_FAILED));
        ALLOWED.put(REFUND_FAILED,   EnumSet.of(REFUND_PENDING));                // retry
        ALLOWED.put(CANCELLED,       EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(REFUNDED,        EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(APPLIED,         EnumSet.of(CONFIRMED, DECLINED, CANCELLED));  // approve, decline, withdraw
        ALLOWED.put(DECLINED,        EnumSet.noneOf(BookingStatus.class));

    }
    public boolean canTransitionTo(BookingStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.get(this).isEmpty();
    }
}
