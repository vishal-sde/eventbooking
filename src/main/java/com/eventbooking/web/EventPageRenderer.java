package com.eventbooking.web;

import com.eventbooking.entity.Event;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Server-side HTML for shareable event pages. The page is the normal single-page app, but with
 * per-event title, description, Open Graph / Twitter tags and schema.org Event data in the head,
 * so WhatsApp, Instagram, Google and others can show a proper preview without running JS.
 */
@Component
public class EventPageRenderer {

    private static final Pattern DEFAULT_TITLE = Pattern.compile("<title>.*?</title>", Pattern.DOTALL);
    private static final Pattern DEFAULT_DESCRIPTION = Pattern.compile("<meta name=\"description\"[^>]*>");
    private static final DateTimeFormatter HUMAN_DATE =
            DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH);
    /** Event times are stored without a zone; the platform operates in India. */
    static final ZoneId EVENT_ZONE = ZoneId.of("Asia/Kolkata");

    private final ObjectMapper objectMapper;
    private final String template;

    public EventPageRenderer(ObjectMapper objectMapper) throws IOException {
        this.objectMapper = objectMapper;
        try (InputStream in = new ClassPathResource("static/index.html").getInputStream()) {
            this.template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The plain app shell, used for unknown or unpublished events. */
    public String shell() {
        return template;
    }

    public String render(Event event, String baseUrl) {
        String url = baseUrl + Slugs.eventPath(event.getId(), event.getName());
        String title = event.getName() + " | Evently";
        String description = description(event);

        StringBuilder head = new StringBuilder(1024);
        head.append("<title>").append(escape(title)).append("</title>\n");
        meta(head, "name", "description", description);
        head.append("    <link rel=\"canonical\" href=\"").append(escape(url)).append("\">\n");
        meta(head, "property", "og:type", "website");
        meta(head, "property", "og:site_name", "Evently");
        meta(head, "property", "og:title", event.getName());
        meta(head, "property", "og:description", description);
        meta(head, "property", "og:url", url);
        String image = publicImage(event, baseUrl);
        if (image != null) {
            meta(head, "property", "og:image", image);
            meta(head, "name", "twitter:card", "summary_large_image");
            meta(head, "name", "twitter:image", image);
        } else {
            meta(head, "name", "twitter:card", "summary");
        }
        meta(head, "name", "twitter:title", event.getName());
        meta(head, "name", "twitter:description", description);
        head.append("    <script type=\"application/ld+json\">")
                .append(jsonLd(event, url, image))
                .append("</script>\n");

        String page = DEFAULT_TITLE.matcher(template).replaceFirst("");
        page = DEFAULT_DESCRIPTION.matcher(page).replaceFirst("");
        int close = page.indexOf("</head>");
        if (close < 0) {
            return page;   // malformed template: serve it rather than fail
        }
        return page.substring(0, close) + head + page.substring(close);
    }

    static String description(Event event) {
        StringBuilder text = new StringBuilder();
        text.append(HUMAN_DATE.format(event.getEventDate())).append(" · ").append(event.getVenue());
        if (event.getCity() != null && !event.getCity().isBlank()) {
            text.append(", ").append(event.getCity());
        }
        text.append(" · ").append(priceLabel(event.getTicketPrice()));
        if (event.getDescription() != null && !event.getDescription().isBlank()) {
            text.append(". ").append(event.getDescription().strip().replaceAll("\\s+", " "));
        }
        return text.length() <= 200 ? text.toString() : text.substring(0, 197).strip() + "...";
    }

    private static String priceLabel(BigDecimal price) {
        return price == null || price.signum() == 0 ? "Free entry" : "Tickets from ₹" + price.stripTrailingZeros().toPlainString();
    }

    /** Link-preview crawlers need an absolute URL: https links as-is, uploaded posters on our own host. */
    private static String publicImage(Event event, String baseUrl) {
        String image = event.getImageUrl();
        if (image == null) return null;
        if (image.matches("^/media/[0-9]{1,18}$")) return baseUrl + image;
        return null;
    }

    private String jsonLd(Event event, String url, String image) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("@context", "https://schema.org");
        data.put("@type", "Event");
        data.put("name", event.getName());
        data.put("startDate", event.getEventDate().atZone(EVENT_ZONE).toOffsetDateTime().toString());
        data.put("eventStatus", switch (event.getStatus()) {
            case CANCELLED -> "https://schema.org/EventCancelled";
            default -> "https://schema.org/EventScheduled";
        });
        data.put("eventAttendanceMode", "https://schema.org/OfflineEventAttendanceMode");
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("@type", "PostalAddress");
        if (event.getCity() != null) address.put("addressLocality", event.getCity());
        address.put("addressCountry", "IN");
        data.put("location", Map.of("@type", "Place", "name", event.getVenue(), "address", address));
        if (event.getDescription() != null) data.put("description", event.getDescription());
        if (image != null) data.put("image", image);
        data.put("url", url);
        Map<String, Object> offer = new LinkedHashMap<>();
        offer.put("@type", "Offer");
        offer.put("url", url);
        offer.put("price", event.getTicketPrice() == null ? "0" : event.getTicketPrice().toPlainString());
        offer.put("priceCurrency", "INR");
        offer.put("availability", event.getAvailableSeats() != null && event.getAvailableSeats() > 0
                ? "https://schema.org/InStock" : "https://schema.org/SoldOut");
        data.put("offers", offer);
        // Organizer text must not be able to close or confuse the <script> block, so the
        // characters HTML cares about are written as JSON unicode escapes.
        return objectMapper.writeValueAsString(data)
                .replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
    }

    private static void meta(StringBuilder head, String attr, String key, String value) {
        head.append("    <meta ").append(attr).append("=\"").append(key)
                .append("\" content=\"").append(escape(value)).append("\">\n");
    }

    static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (char c : value.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
