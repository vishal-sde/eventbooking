package com.eventbooking.controller;

import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.DoorDto;
import com.eventbooking.service.Actor;
import com.eventbooking.service.DoorLinkService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class DoorController {
    private final DoorLinkService doorLinkService;

    // ── organizer (owner or admin): /api/organizer/** is restricted in SecurityConfig ──

    @PostMapping("/api/organizer/events/{eventId}/door-links")
    @ResponseStatus(HttpStatus.CREATED)
    public DoorDto.Created create(@PathVariable Long eventId, @Valid @RequestBody DoorDto.CreateRequest request,
                                  @AuthenticationPrincipal Jwt jwt) {
        return doorLinkService.create(eventId, request.label(), Actor.from(jwt));
    }

    @GetMapping("/api/organizer/events/{eventId}/door-links")
    public List<DoorDto.Link> list(@PathVariable Long eventId, @AuthenticationPrincipal Jwt jwt) {
        return doorLinkService.list(eventId, Actor.from(jwt));
    }

    @DeleteMapping("/api/organizer/events/{eventId}/door-links/{linkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable Long eventId, @PathVariable Long linkId, @AuthenticationPrincipal Jwt jwt) {
        doorLinkService.revoke(eventId, linkId, Actor.from(jwt));
    }

    // ── volunteer: no account; the X-Door-Token header carries the link's secret ──

    @GetMapping("/api/door/session")
    public DoorDto.Session session(@RequestHeader(value = "X-Door-Token", required = false) String token) {
        return doorLinkService.session(token);
    }

    @PostMapping("/api/door/check-in")
    public CheckInDto.Result checkIn(@RequestHeader(value = "X-Door-Token", required = false) String token,
                                     @Valid @RequestBody CheckInDto.Request request) {
        return doorLinkService.checkIn(token, request);
    }
}
