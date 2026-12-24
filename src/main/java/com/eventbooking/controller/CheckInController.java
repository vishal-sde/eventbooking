package com.eventbooking.controller;

import com.eventbooking.dto.CheckInDto;
import com.eventbooking.service.Actor;
import com.eventbooking.service.CheckInService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class CheckInController {
    private final CheckInService checkInService;

    /** Attendee: the signed QR token for their confirmed booking. */
    @GetMapping("/api/bookings/{reference}/ticket")
    public CheckInDto.Ticket ticket(@PathVariable String reference) {
        return checkInService.ticket(reference);
    }

    /** Organizer/admin at the door (access to /api/organizer/** is set in SecurityConfig). */
    @PostMapping("/api/organizer/events/{eventId}/check-in")
    public CheckInDto.Result checkIn(@PathVariable Long eventId, @Valid @RequestBody CheckInDto.Request request,
                                     @AuthenticationPrincipal Jwt jwt) {
        return checkInService.checkIn(eventId, request, Actor.from(jwt));
    }

    @GetMapping(value = "/api/organizer/events/{eventId}/attendees.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> attendeesCsv(@PathVariable Long eventId,
                                               @org.springframework.web.bind.annotation.RequestParam(required = false) Long subEvent,
                                               @AuthenticationPrincipal Jwt jwt) {
        // ?subEvent=ID exports one competition's participants only.
        String csv = subEvent == null ? checkInService.attendeesCsv(eventId, Actor.from(jwt))
                : checkInService.attendeesCsv(eventId, Actor.from(jwt), subEvent);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"attendees-event-" + eventId + ".csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(csv);
    }

    @GetMapping("/api/organizer/events/{eventId}/attendees")
    public CheckInDto.AttendeeList attendees(@PathVariable Long eventId, @AuthenticationPrincipal Jwt jwt) {
        return checkInService.attendees(eventId, Actor.from(jwt));
    }
}
