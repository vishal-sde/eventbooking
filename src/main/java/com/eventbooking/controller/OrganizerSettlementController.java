package com.eventbooking.controller;

import com.eventbooking.dto.SettlementDto;
import com.eventbooking.service.Actor;
import com.eventbooking.service.PayoutProfileService;
import com.eventbooking.service.SettlementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** An organizer's own payout details, earnings and payouts. /api/organizer/** is ORGANIZER or ADMIN only. */
@RestController
@RequestMapping("/api/organizer")
@RequiredArgsConstructor
public class OrganizerSettlementController {

    private final PayoutProfileService profileService;
    private final SettlementService settlementService;

    @GetMapping("/payout-profile")
    public ResponseEntity<SettlementDto.Profile> profile(@AuthenticationPrincipal Jwt jwt) {
        return profileService.get(Actor.from(jwt).userId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** Saving always sends the details back for review, so payouts can't be redirected silently. */
    @PutMapping("/payout-profile")
    public SettlementDto.Profile saveProfile(@AuthenticationPrincipal Jwt jwt,
                                             @Valid @RequestBody SettlementDto.ProfileRequest request) {
        return profileService.submit(Actor.from(jwt).userId(), request);
    }

    @GetMapping("/earnings")
    public SettlementDto.Summary earnings(@AuthenticationPrincipal Jwt jwt) {
        return settlementService.organizerSummary(Actor.from(jwt).userId());
    }

    @GetMapping(value = "/earnings.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> earningsCsv(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"earnings.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(settlementService.organizerCsv(Actor.from(jwt).userId()));
    }
}
