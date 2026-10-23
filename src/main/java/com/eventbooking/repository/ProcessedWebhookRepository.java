package com.eventbooking.repository;

import com.eventbooking.entity.ProcessedWebhook;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedWebhookRepository extends JpaRepository<ProcessedWebhook, Long> {
    boolean existsByProviderAndEventId(String provider, String eventId);
}