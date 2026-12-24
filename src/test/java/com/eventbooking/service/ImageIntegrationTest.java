package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Poster storage against real MySQL (migration V113, LONGBLOB round trip, upload limit). */
class ImageIntegrationTest extends AbstractIntegrationTest {

    private static final long UPLOADER = 987_654L;

    @Autowired private ImageService imageService;
    @Autowired private JdbcClient jdbc;
    @Autowired private EventService eventService;
    @Autowired private com.eventbooking.repository.EventRepository eventRepository;

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM event_images WHERE uploader_id = ?").param(UPLOADER).update();
    }

    private static byte[] jpeg(int size) {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) 7);
        data[0] = (byte) 0xFF; data[1] = (byte) 0xD8; data[2] = (byte) 0xFF;
        return data;
    }

    @Test
    void storesAndServesTheExactBytes() {
        byte[] original = jpeg(300_000);

        long id = imageService.store(UPLOADER, original);
        ImageService.StoredImage loaded = imageService.load(id).orElseThrow();

        assertThat(loaded.contentType()).isEqualTo("image/jpeg");
        assertThat(loaded.data()).isEqualTo(original);
        assertThat(imageService.load(id + 1_000_000)).isEmpty();
    }

    @Test
    void rejectsOversizedAndNonImageFiles() {
        assertThatThrownBy(() -> imageService.store(UPLOADER, jpeg(ImageService.MAX_BYTES + 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> imageService.store(UPLOADER, "<svg/>".getBytes()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitsUploadsPerHour() {
        for (int i = 0; i < ImageService.MAX_UPLOADS_PER_HOUR; i++) {
            imageService.store(UPLOADER, jpeg(16));
        }
        assertThatThrownBy(() -> imageService.store(UPLOADER, jpeg(16)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("limit");
    }

    private void age(long id, int hours) {
        jdbc.sql("UPDATE event_images SET created_at = ? WHERE id = ?")
                .params(java.time.LocalDateTime.now().minusHours(hours), id).update();
    }

    @Test
    void limitsUploadsPerDay() {
        for (int i = 0; i < ImageService.MAX_UPLOADS_PER_DAY; i++) {
            long id = imageService.store(UPLOADER, jpeg(16));
            age(id, 2);   // spread over the day, so the hourly cap isn't what stops us
        }
        assertThatThrownBy(() -> imageService.store(UPLOADER, jpeg(16)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Daily upload limit");
    }

    @Test
    void anUploadNoEventUsesStopsBeingServedAfterADayAndIsCleanedUp() {
        long orphan = imageService.store(UPLOADER, jpeg(16));
        long poster = imageService.store(UPLOADER, jpeg(16));
        Long eventId = eventService.create(com.eventbooking.dto.EventDto.CreateRequest.builder()
                .name("Poster test").venue("Hall").eventDate(java.time.LocalDateTime.now().plusDays(3))
                .totalSeats(10).ticketPrice(java.math.BigDecimal.ZERO).imageUrl("/media/" + poster).build(),
                Actor.admin(UPLOADER)).getId();
        try {
            assertThat(imageService.load(orphan)).isPresent();   // the form preview right after upload
            assertThat(imageService.load(orphan).orElseThrow().attached()).isFalse();
            age(orphan, 25);
            age(poster, 25);

            assertThat(imageService.load(orphan)).as("free hosting for anyone").isEmpty();
            assertThat(imageService.load(poster)).isPresent();
            assertThat(imageService.load(poster).orElseThrow().attached()).isTrue();

            assertThat(imageService.deleteOrphans()).isGreaterThanOrEqualTo(1);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM event_images WHERE id = ?").param(orphan).query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM event_images WHERE id = ?").param(poster).query(Long.class).single()).isOne();
        } finally {
            eventRepository.deleteById(eventId);
        }
    }
}
