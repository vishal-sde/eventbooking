package com.eventbooking.controller;

import com.eventbooking.dto.RegistrationDto;
import com.eventbooking.service.Actor;
import com.eventbooking.service.RegistrationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Organizer/admin only: /api/organizer/** is restricted in SecurityConfig; ownership is checked in the service. */
@RestController
@RequestMapping("/api/organizer/events/{eventId}/registrations")
@RequiredArgsConstructor
public class RegistrationController {
    private final RegistrationService registrationService;

    @GetMapping
    public RegistrationDto.Overview list(@PathVariable Long eventId, @AuthenticationPrincipal Jwt jwt) {
        return registrationService.overview(eventId, Actor.from(jwt));
    }

    @PostMapping("/decisions")
    public RegistrationDto.DecisionResult decide(@PathVariable Long eventId,
                                                 @Valid @RequestBody RegistrationDto.DecisionRequest request,
                                                 @AuthenticationPrincipal Jwt jwt) {
        return registrationService.decide(eventId, request.decision(), request.bookingRefs(), Actor.from(jwt));
    }
}
