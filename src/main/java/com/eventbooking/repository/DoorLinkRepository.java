package com.eventbooking.repository;

import com.eventbooking.entity.DoorLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DoorLinkRepository extends JpaRepository<DoorLink, Long> {
    Optional<DoorLink> findByTokenHash(String tokenHash);
    List<DoorLink> findByEventIdOrderByCreatedAtDesc(Long eventId);
    long countByEventIdAndRevokedAtIsNull(Long eventId);
}
