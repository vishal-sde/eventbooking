package com.eventbooking.web;

import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class EventPageRendererTest {

    private EventPageRenderer renderer;
    private Event event;

    @BeforeEach
    void setUp() throws Exception {
        renderer = new EventPageRenderer(JsonMapper.builder().build());
        event = Event.builder()
                .id(42L).name("Tech Fest").venue("Main Ground").city("Pune")
                .eventDate(LocalDateTime.of(2027, 2, 14, 18, 30))
                .totalSeats(100).availableSeats(40)
                .ticketPrice(new BigDecimal("299.00"))
                .status(Status.UPCOMING).approvalStatus(ApprovalStatus.APPROVED)
                .imageUrl("/media/77")
                .description("Talks, demos and food.")
                .build();
    }

    @Test
    void addsPreviewTagsWithAbsoluteUrls() {
        String html = renderer.render(event, "https://evently.in");

        assertThat(html).contains("<title>Tech Fest | Evently</title>");
        assertThat(html).contains("<meta property=\"og:title\" content=\"Tech Fest\">");
        assertThat(html).contains("<meta property=\"og:url\" content=\"https://evently.in/e/42-tech-fest\">");
        assertThat(html).contains("<meta property=\"og:image\" content=\"https://evently.in/media/77\">");
        assertThat(html).contains("<link rel=\"canonical\" href=\"https://evently.in/e/42-tech-fest\">");
        assertThat(html).contains("\"@type\":\"Event\"").contains("\"startDate\":\"2027-02-14T18:30+05:30\"");
        assertThat(html).contains("Tickets from ₹299");
    }

    @Test
    void replacesTheDefaultTitleAndDescription() {
        String html = renderer.render(event, "https://evently.in");

        assertThat(html).doesNotContain("Find your next experience");
        assertThat(html.split("<title>", -1)).hasSize(2);
        assertThat(html.split("<meta name=\"description\"", -1)).hasSize(2);
        // The rest of the app is untouched.
        assertThat(html).contains("<script src=\"/js/app.js\"></script>");
    }

    @Test
    void escapesOrganizerTextInTagsAndJson() {
        event.setName("\"><script>alert(1)</script>");
        event.setDescription("</script><script>alert(2)</script>");

        String html = renderer.render(event, "https://evently.in");

        assertThat(html).doesNotContain("<script>alert(");
        assertThat(html).contains("&quot;&gt;&lt;script&gt;");
        assertThat(html).contains("\\u003c/script\\u003e");
    }

    @Test
    void freeEventsAndNonHttpsImages() {
        event.setTicketPrice(BigDecimal.ZERO);
        event.setImageUrl("http://insecure.example.com/x.jpg");

        String html = renderer.render(event, "https://evently.in");

        assertThat(html).contains("Free entry");
        assertThat(html).doesNotContain("og:image");
        assertThat(html).contains("<meta name=\"twitter:card\" content=\"summary\">");
    }

    @Test
    void uploadedPosterBecomesAnAbsolutePreviewImage() {
        event.setImageUrl("/media/42");

        String html = renderer.render(event, "https://evently.in");

        assertThat(html).contains("<meta property=\"og:image\" content=\"https://evently.in/media/42\">");
    }

    @Test
    void longDescriptionsAreTrimmed() {
        event.setDescription("word ".repeat(200));

        assertThat(EventPageRenderer.description(event)).hasSizeLessThanOrEqualTo(200).endsWith("...");
    }
}
