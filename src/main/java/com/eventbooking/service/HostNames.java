package com.eventbooking.service;

import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fills in "Hosted by ..." on public event responses with one query per page of events.
 * Uses the organizer's host name (e.g. "GDG Pune"), falling back to their own name.
 */
@Component
@RequiredArgsConstructor
public class HostNames {

    private final UserRepository userRepository;

    public static String displayName(User user) {
        if (user == null || user.getEmail() == null
                || user.getEmail().endsWith(AccountDeletionService.DELETED_EMAIL_DOMAIN)) {
            return null;
        }
        String host = user.getHostName();
        return host != null && !host.isBlank() ? host.trim() : user.getName();
    }

    public void fill(Collection<EventDto.Response> events) {
        List<Long> ids = events.stream().map(EventDto.Response::getOrganizerId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return;
        Map<Long, User> users = userRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        events.forEach(e -> e.setOrganizerName(e.getOrganizerId() == null ? null : displayName(users.get(e.getOrganizerId()))));
    }

    public void fill(EventDto.Response event) {
        fill(List.of(event));
    }
}
