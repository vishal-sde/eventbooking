package com.eventbooking.web;

import java.text.Normalizer;
import java.util.Locale;

/** URL slugs for event pages. Keep in step with slugify() in static/js/app.js. */
public final class Slugs {
    private static final int MAX_LENGTH = 60;

    private Slugs() {}

    public static String of(String name) {
        if (name == null) {
            return "event";
        }
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String slug = ascii.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.length() > MAX_LENGTH) {
            slug = slug.substring(0, MAX_LENGTH).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? "event" : slug;
    }

    /** "/e/42-tech-fest-2027" */
    public static String eventPath(Long id, String name) {
        return "/e/" + id + "-" + of(name);
    }
}
