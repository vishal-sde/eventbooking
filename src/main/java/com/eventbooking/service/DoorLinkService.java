package com.eventbooking.service;

import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.DoorDto;
import com.eventbooking.entity.DoorLink;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.DoorLinkRepository;
import com.eventbooking.repository.EventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Volunteer door links. The secret goes in the URL fragment (after #), which browsers never send to
 * servers, and only its SHA-256 is stored. A link works until the organizer turns it off, the event
 * is cancelled or completed, or a day has passed since the event started.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DoorLinkService {

    static final int MAX_ACTIVE_LINKS = 20;
    static final int VALID_HOURS_AFTER_START = 24;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DoorLinkRepository doorLinkRepository;
    private final EventRepository eventRepository;
    private final CheckInService checkInService;

    @Transactional
    public DoorDto.Created create(Long eventId, String label, Actor actor) {
        Event event = manageableEvent(eventId, actor);
        if (event.getStatus() == Status.CANCELLED || event.getStatus() == Status.COMPLETED) {
            throw new IllegalStateException("This event is over, so it doesn't need door links");
        }
        if (doorLinkRepository.countByEventIdAndRevokedAtIsNull(eventId) >= MAX_ACTIVE_LINKS) {
            throw new IllegalStateException("An event can have at most " + MAX_ACTIVE_LINKS + " active door links");
        }
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        DoorLink link = doorLinkRepository.save(DoorLink.builder()
                .eventId(eventId).tokenHash(hash(token)).label(label.trim())
                .createdBy(actor.userId()).createdAt(LocalDateTime.now()).build());
        log.info("Door link {} created for event {}", link.getId(), eventId);
        return new DoorDto.Created(link.getId(), link.getLabel(), token, link.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<DoorDto.Link> list(Long eventId, Actor actor) {
        manageableEvent(eventId, actor);
        return doorLinkRepository.findByEventIdOrderByCreatedAtDesc(eventId).stream()
                .map(l -> new DoorDto.Link(l.getId(), l.getLabel(), l.getCreatedAt(), l.getRevokedAt() == null))
                .toList();
    }

    @Transactional
    public void revoke(Long eventId, Long linkId, Actor actor) {
        manageableEvent(eventId, actor);
        DoorLink link = doorLinkRepository.findById(linkId)
                .filter(l -> l.getEventId().equals(eventId))
                .orElseThrow(() -> new ResourceNotFoundException("Door link not found"));
        if (link.getRevokedAt() == null) {
            link.setRevokedAt(LocalDateTime.now());
            doorLinkRepository.save(link);
        }
    }

    @Transactional(readOnly = true)
    public DoorDto.Session session(String token) {
        DoorLink link = resolve(token);
        Event event = eventRepository.findById(link.getEventId()).orElseThrow();
        CheckInDto.AttendeeList counts = checkInService.attendeesForDoor(event);
        return new DoorDto.Session(event.getId(), event.getName(), event.getVenue(), event.getEventDate(),
                link.getLabel(), counts.seats(), counts.checkedInSeats());
    }

    @Transactional
    public CheckInDto.Result checkIn(String token, CheckInDto.Request request) {
        DoorLink link = resolve(token);
        Event event = eventRepository.findById(link.getEventId()).orElseThrow();
        return checkInService.admit(event, request, null);
    }

    /** The link behind a secret, if it may still be used; otherwise one clear message for every case. */
    private DoorLink resolve(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            throw new AccessDeniedException("This door link isn't valid");
        }
        DoorLink link = doorLinkRepository.findByTokenHash(hash(token.trim()))
                .orElseThrow(() -> new AccessDeniedException("This door link isn't valid"));
        Event event = eventRepository.findById(link.getEventId()).orElse(null);
        boolean usable = link.getRevokedAt() == null && event != null
                && event.getStatus() != Status.CANCELLED && event.getStatus() != Status.COMPLETED
                && LocalDateTime.now().isBefore(event.getEventDate().plusHours(VALID_HOURS_AFTER_START));
        if (!usable) {
            throw new AccessDeniedException("This door link has been turned off or has expired. Ask the organizer for a new one.");
        }
        return link;
    }

    private Event manageableEvent(Long eventId, Actor actor) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        if (actor == null || !(actor.admin() || actor.owns(event.getOrganizerId()))) {
            throw new AccessDeniedException("You can only manage door links for your own events");
        }
        return event;
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
