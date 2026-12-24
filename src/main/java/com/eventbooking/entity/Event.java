package com.eventbooking.entity;


import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "events")
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String venue;

    @Column(nullable = false)
    private LocalDateTime eventDate;

    @Column(nullable = false)
    private Integer totalSeats;

    @Column(nullable = false)
    private Integer availableSeats;

    @Column(nullable = false,precision = 12,scale = 2)
    private BigDecimal ticketPrice;

    @Enumerated(value = EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(length = 500)
    private String imageUrl;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(value = EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private Category category = Category.OTHER;

    @Column(length = 120)
    private String city;

    /** Owner of the event; null for platform-created (legacy/admin) events. */
    @Column(name = "organizer_id")
    private Long organizerId;

    @Enumerated(value = EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private ApprovalStatus approvalStatus = ApprovalStatus.APPROVED;

    @Column(length = 500)
    private String rejectionReason;

    /** Registrations wait for the organizer's approval (shortlisting). Free events only for now. */
    @Column(nullable = false)
    @Builder.Default
    private boolean requiresApproval = false;

    /** No new registrations after this moment; null means open until the event starts. */
    private LocalDateTime registrationDeadline;

    /** Organizer's registration questions as JSON (see RegistrationForms); null for none. */
    @Column(columnDefinition = "TEXT")
    private String registrationQuestions;

    /** Who gets a participation certificate. */
    @Enumerated(value = EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private CertificateMode certificates = CertificateMode.OFF;

    /** Printed under the signature line, e.g. "Dr. R. Kumar, Convener"; null prints the host name. */
    @Column(name = "certificate_signatory", length = 120)
    private String certificateSignatory;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(nullable = false,updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    private void onCreate(){
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    private void onUpdate(){
        updatedAt = LocalDateTime.now();
    }

    @OneToMany(mappedBy = "event",cascade = CascadeType.ALL,fetch = FetchType.LAZY)
    @Builder.Default
    private List<Booking> bookings = new ArrayList<>();

}
