package com.eventbooking.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false,unique = true)
    private String email;

    @Column(nullable = false)
    private String phone;

    @Column(nullable = false)
    private String password;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    /** Shown as "Hosted by ..." on this organizer's events; null means use {@link #name}. */
    @Column(name = "host_name", length = 80)
    private String hostName;

    /** Commission override in basis points (250 = 2.5%); null means the platform default. */
    @Column(name = "commission_bps")
    private Integer commissionBps;

    @Column(nullable = false)
    private boolean emailVerified;

    @Column(nullable = false,updatable = false)
    private LocalDateTime createdAt;

    /** Bumped on every credential change; tokens carrying an older value are rejected. */
    @Column(nullable = false)
    @Builder.Default
    private int tokenVersion = 0;

    @PrePersist
    private void onCreate(){
        createdAt = LocalDateTime.now();
    }

    @OneToMany(mappedBy = "user",cascade = CascadeType.ALL,fetch = FetchType.LAZY)
    @Builder.Default
    private List<Booking> bookings = new ArrayList<>();
}