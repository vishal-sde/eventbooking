package com.eventbooking.service;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** Who is making a request, as far as event ownership and moderation are concerned. */
public record Actor(Long userId, boolean admin) {

    public static Actor admin(Long userId) {
        return new Actor(userId, true);
    }

    public static Actor of(Long userId) {
        return new Actor(userId, false);
    }

    /** Builds the actor from the validated JWT; returns null for anonymous callers. */
    public static Actor from(Jwt jwt) {
        if (jwt == null) {
            return null;
        }
        Number id = jwt.getClaim("userId");
        boolean admin = SecurityContextHolder.getContext().getAuthentication() != null
                && SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        return new Actor(id == null ? null : id.longValue(), admin);
    }

    public boolean owns(Long organizerId) {
        return userId != null && userId.equals(organizerId);
    }
}
