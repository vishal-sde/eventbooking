package com.eventbooking.web;

import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.repository.EventRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public, crawlable pages: /e/{id}-{slug}, /sitemap.xml and /robots.txt. */
@RestController
public class EventPageController {

    private static final Pattern ID_SLUG = Pattern.compile("^(\\d{1,18})(?:-([a-z0-9-]*))?$");
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, java.nio.charset.StandardCharsets.UTF_8);
    private static final int SITEMAP_LIMIT = 5000;

    private final EventRepository eventRepository;
    private final EventPageRenderer renderer;
    private final String configuredBaseUrl;

    public EventPageController(EventRepository eventRepository, EventPageRenderer renderer,
                               @Value("${app.public-base-url:}") String configuredBaseUrl) {
        this.eventRepository = eventRepository;
        this.renderer = renderer;
        this.configuredBaseUrl = configuredBaseUrl == null ? "" : configuredBaseUrl.replaceAll("/+$", "");
    }

    @GetMapping("/e/{idSlug}")
    public ResponseEntity<String> eventPage(@PathVariable String idSlug, HttpServletRequest request) {
        Matcher match = ID_SLUG.matcher(idSlug);
        Event event = match.matches()
                ? eventRepository.findById(Long.parseLong(match.group(1))).orElse(null)
                : null;
        if (event == null || event.getApprovalStatus() != ApprovalStatus.APPROVED) {
            // Still serve the app: an organizer opening their own pending event gets it through
            // the authenticated API call the page makes. Crawlers just see a 404.
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.noStore())
                    .contentType(HTML)
                    .body(renderer.shell());
        }
        String canonicalPath = Slugs.eventPath(event.getId(), event.getName());
        if (!canonicalPath.equals("/e/" + idSlug)) {
            // Old or hand-typed slug: one canonical URL per event is better for search and sharing.
            return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
                    .header(HttpHeaders.LOCATION, canonicalPath)
                    .build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .contentType(HTML)
                .body(renderer.render(event, baseUrl(request)));
    }

    /** Volunteer scanner page. The secret is in the #fragment, which never reaches the server. */
    @GetMapping("/door")
    public ResponseEntity<String> doorPage() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex")
                .header("Referrer-Policy", "no-referrer")
                .contentType(HTML)
                .body(renderer.shell());
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> sitemap(HttpServletRequest request) {
        String base = baseUrl(request);
        List<Event> events = eventRepository.findPublicUpcoming(LocalDateTime.now(),
                PageRequest.of(0, SITEMAP_LIMIT, Sort.by("eventDate").ascending()));
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n")
                .append("  <url><loc>").append(EventPageRenderer.escape(base + "/")).append("</loc></url>\n");
        for (Event event : events) {
            xml.append("  <url><loc>")
                    .append(EventPageRenderer.escape(base + Slugs.eventPath(event.getId(), event.getName())))
                    .append("</loc><lastmod>")
                    .append(event.getUpdatedAt().toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE))
                    .append("</lastmod></url>\n");
        }
        xml.append("</urlset>\n");
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic()).body(xml.toString());
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String robots(HttpServletRequest request) {
        return "User-agent: *\nDisallow: /api/\nAllow: /\n\nSitemap: " + baseUrl(request) + "/sitemap.xml\n";
    }

    /**
     * Set PUBLIC_BASE_URL in production. The request-derived fallback is only right when the
     * proxy's forwarded headers are trusted; otherwise links may come out as http://.
     */
    private String baseUrl(HttpServletRequest request) {
        if (!configuredBaseUrl.isEmpty()) {
            return configuredBaseUrl;
        }
        return ServletUriComponentsBuilder.fromContextPath(request).build().toUriString().replaceAll("/+$", "");
    }
}
