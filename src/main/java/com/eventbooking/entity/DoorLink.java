package com.eventbooking.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A link that lets a volunteer scan tickets for one event without an account. */
@Entity
@Table(name = "event_door_links")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DoorLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    /** SHA-256 (hex) of the secret in the link; the secret itself is never stored. */
    @Column(name = "token_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String tokenHash;

    @Column(nullable = false, length = 60)
    private String label;

    @Column(name = "created_by", nullable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;
}
