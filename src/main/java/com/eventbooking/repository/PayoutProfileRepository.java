package com.eventbooking.repository;

import com.eventbooking.entity.PayoutProfile;
import com.eventbooking.entity.PayoutProfileStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PayoutProfileRepository extends JpaRepository<PayoutProfile, Long> {
    Optional<PayoutProfile> findByUserId(Long userId);

    List<PayoutProfile> findByStatusOrderBySubmittedAtAsc(PayoutProfileStatus status);

    boolean existsByUserIdAndStatus(Long userId, PayoutProfileStatus status);
}
