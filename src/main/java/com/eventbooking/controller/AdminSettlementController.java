package com.eventbooking.controller;

import com.eventbooking.dto.SettlementDto;
import com.eventbooking.entity.PayoutProfileStatus;
import com.eventbooking.entity.PayoutStatus;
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

import java.util.List;
import java.util.Map;

/** Verification, balances and payouts. /api/admin/** is ADMIN only (SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminSettlementController {

    private final PayoutProfileService profileService;
    private final SettlementService settlementService;

    @GetMapping("/payout-profiles")
    public List<SettlementDto.ProfileReview> profiles(@RequestParam(defaultValue = "PENDING_REVIEW") PayoutProfileStatus status) {
        return profileService.list(status);
    }

    @PostMapping("/payout-profiles/{userId}/verify")
    public SettlementDto.Profile verify(@PathVariable Long userId, @AuthenticationPrincipal Jwt jwt) {
        return profileService.verify(userId, Actor.from(jwt).userId());
    }

    @PostMapping("/payout-profiles/{userId}/reject")
    public SettlementDto.Profile reject(@PathVariable Long userId, @AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody SettlementDto.RejectRequest request) {
        return profileService.reject(userId, Actor.from(jwt).userId(), request.reason());
    }

    @GetMapping("/settlements")
    public List<SettlementDto.Balance> balances() {
        return settlementService.balances();
    }

    @PostMapping("/settlements/{organizerId}/payouts")
    public SettlementDto.PayoutLine createPayout(@PathVariable Long organizerId, @AuthenticationPrincipal Jwt jwt,
                                                 @Valid @RequestBody(required = false) SettlementDto.CreatePayoutRequest request) {
        return settlementService.createPayout(organizerId, Actor.from(jwt).userId(), request == null ? null : request.notes());
    }

    @PutMapping("/organizers/{organizerId}/commission")
    public Map<String, Double> commission(@PathVariable Long organizerId, @RequestBody SettlementDto.CommissionRequest request) {
        return Map.of("commissionPercent", settlementService.setCommission(organizerId, request.percent()));
    }

    @GetMapping("/payouts")
    public List<SettlementDto.PayoutLine> payouts(@RequestParam(required = false) PayoutStatus status) {
        return settlementService.payouts(status);
    }

    @GetMapping("/payouts/{id}")
    public SettlementDto.PayoutDetail payout(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return settlementService.payoutDetail(id, Actor.from(jwt).userId());
    }

    @PostMapping("/payouts/{id}/paid")
    public SettlementDto.PayoutLine markPaid(@PathVariable Long id, @Valid @RequestBody SettlementDto.MarkPaidRequest request) {
        return settlementService.markPaid(id, request.reference(), request.notes());
    }

    @PostMapping("/payouts/{id}/cancel")
    public SettlementDto.PayoutLine cancel(@PathVariable Long id) {
        return settlementService.cancelPayout(id);
    }

    @GetMapping(value = "/payouts/{id}/entries.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> payoutCsv(@PathVariable Long id) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"payout-" + id + ".csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(settlementService.payoutCsv(id));
    }
}
