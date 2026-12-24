package com.eventbooking.entity;

/** Moderation state of an event. Only APPROVED events are public and bookable. */
public enum ApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED
}
