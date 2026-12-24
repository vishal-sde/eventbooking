package com.eventbooking.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "bookings",indexes = {@Index(name = "id_booking_ref",columnList = "bookingRef"),
                                    @Index(name = "id_booking_user_event",columnList = "user_id,event_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false,unique = true)
    private String bookingRef;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id",nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "event_id",nullable = false)
    private Event event;

    @Column(nullable = false)
    private Integer seatsBooked;

    @Column(nullable = false,precision = 12,scale = 2)
    private BigDecimal totalAmount;

    @Enumerated(value = EnumType.STRING)
    @Column(nullable = false)
    private BookingStatus status;

    @Column(nullable = false,updatable = false)
    private LocalDateTime bookedAt;

    private LocalDateTime cancelledAt;

    private LocalDateTime expiresAt;

    /** Set once, when the ticket is scanned at the door. */
    private LocalDateTime checkedInAt;

    /** User id of the organizer or admin who checked this booking in. */
    private Long checkedInBy;

    /** When the "your event is coming up" email went out; null until then. */
    private LocalDateTime reminderSentAt;

    /** Answers to the event's registration questions as JSON (see RegistrationForms). */
    @Column(columnDefinition = "TEXT")
    private String answers;

    /** Names of the chosen sub-events ("Quiz, Paper presentation"); null for events without them. */
    @Column(name = "session_names", length = 1000)
    private String sessionNames;

    /** Public ID of this booking's participation certificate; set when first issued. */
    @Column(name = "certificate_code", length = 10, unique = true)
    private String certificateCode;

    @PrePersist
    private void onCreate(){
        bookedAt  = LocalDateTime.now();
        if(bookingRef == null){
            bookingRef = "BK-" + UUID.randomUUID().toString().substring(0,8).toUpperCase();
        }
    }
}
