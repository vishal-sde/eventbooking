package com.eventbooking.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** The site's public address for links printed on certificates. Set PUBLIC_BASE_URL in production. */
@Component
public class PublicUrls {

    private final String configured;

    public PublicUrls(@Value("${app.public-base-url:}") String configured) {
        this.configured = configured == null ? "" : configured.trim().replaceAll("/+$", "");
    }

    public String base(HttpServletRequest request) {
        if (!configured.isEmpty()) {
            return configured;
        }
        return ServletUriComponentsBuilder.fromContextPath(request).build().toUriString().replaceAll("/+$", "");
    }
}
