package com.eventbooking.entity;

/** Who gets a participation certificate for an event. Awards (winners) are separate. */
public enum CertificateMode {
    /** No certificates. */
    OFF,
    /** Everyone with a confirmed registration, once the event has started. */
    EVERYONE,
    /** Only people admitted at the door. */
    CHECKED_IN
}
