package com.eventbooking.web;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Terms, privacy, refund policy and help centre at short public URLs (/terms, /privacy, ...).
 * Payment providers and app stores ask for exactly these links, so they must load without the app.
 */
@Controller
public class LegalPageController {

    static final String[] PAGES = {"terms", "privacy", "refunds", "help"};

    private static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);

    private final Map<String, String> pages = Stream.of(PAGES)
            .collect(Collectors.toUnmodifiableMap(Function.identity(), LegalPageController::load));

    @GetMapping("/{page:terms|privacy|refunds|help}")
    public ResponseEntity<String> page(@PathVariable String page) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
                .contentType(HTML)
                .body(pages.get(page));
    }

    private static String load(String page) {
        try {
            return new ClassPathResource("static/legal/" + page + ".html").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Missing static/legal/" + page + ".html", e);
        }
    }
}
