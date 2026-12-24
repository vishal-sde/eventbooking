package com.eventbooking.service;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Poster images. Plain JDBC rather than a JPA entity so a multi-megabyte blob is never held in
 * the persistence context, and is read only when an image is actually served.
 */
@Service
public class ImageService {

    public static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_UPLOADS_PER_HOUR = 30;
    static final int MAX_UPLOADS_PER_DAY = 60;
    /** How long a fresh upload is served before it must belong to an event (the form preview needs it). */
    static final java.time.Duration UNATTACHED_GRACE = java.time.Duration.ofHours(24);

    /** {@code attached}: used by an event that isn't rejected, so it may be cached for good. */
    public record StoredImage(String contentType, byte[] data, boolean attached) {
        public StoredImage(String contentType, byte[] data) {
            this(contentType, data, true);
        }
    }

    private final JdbcClient jdbc;

    public ImageService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores an uploaded image and returns its id. Only JPEG, PNG and WebP are accepted. */
    public long store(Long uploaderId, byte[] data) {
        if (uploaderId == null) {
            throw new IllegalStateException("Could not identify the uploader");
        }
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("The file is empty");
        }
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException("Images must be 2 MB or smaller");
        }
        String contentType = detectType(data);
        if (contentType == null) {
            throw new IllegalArgumentException("Only JPEG, PNG or WebP images are allowed");
        }
        LocalDateTime now = LocalDateTime.now();
        Long recent = jdbc.sql("SELECT COUNT(*) FROM event_images WHERE uploader_id = ? AND created_at > ?")
                .params(uploaderId, now.minusHours(1))
                .query(Long.class).single();
        if (recent >= MAX_UPLOADS_PER_HOUR) {
            throw new IllegalStateException("Upload limit reached. Please try again in an hour.");
        }
        Long today = jdbc.sql("SELECT COUNT(*) FROM event_images WHERE uploader_id = ? AND created_at > ?")
                .params(uploaderId, now.minusDays(1))
                .query(Long.class).single();
        if (today >= MAX_UPLOADS_PER_DAY) {
            throw new IllegalStateException("Daily upload limit reached. Please try again tomorrow.");
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO event_images (uploader_id, content_type, bytes, data, created_at) VALUES (?, ?, ?, ?, ?)")
                .params(uploaderId, contentType, data.length, data, now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    /**
     * Served only while it is a poster of an event that isn't rejected, or during the first day
     * after upload (the organizer's form preview). Otherwise /media would be free public hosting
     * for anything anyone uploads, with no review.
     */
    public Optional<StoredImage> load(long id) {
        return jdbc.sql("""
                SELECT i.content_type, i.data, i.created_at,
                       EXISTS (SELECT 1 FROM events e
                                WHERE e.image_url = CONCAT('/media/', i.id)
                                  AND e.approval_status <> 'REJECTED') AS attached
                  FROM event_images i WHERE i.id = ?""")
                .param(id)
                .query((rs, n) -> new Row(new StoredImage(rs.getString(1), rs.getBytes(2), rs.getBoolean(4)),
                        rs.getTimestamp(3).toLocalDateTime()))
                .optional()
                .filter(row -> row.image().attached()
                        || row.createdAt().isAfter(LocalDateTime.now().minus(UNATTACHED_GRACE)))
                .map(Row::image);
    }

    private record Row(StoredImage image, LocalDateTime createdAt) {}

    /** Deletes uploads that never became (or stopped being) a poster of an event. */
    public int deleteOrphans() {
        return jdbc.sql("""
                DELETE FROM event_images
                 WHERE created_at < ?
                   AND NOT EXISTS (SELECT 1 FROM events e WHERE e.image_url = CONCAT('/media/', event_images.id))""")
                .param(LocalDateTime.now().minus(UNATTACHED_GRACE))
                .update();
    }

    /**
     * Identifies the format from the file's first bytes, never from its name or the browser's
     * claimed type. SVG and everything else are refused: an SVG can carry script.
     */
    static String detectType(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G'
                && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) {
            return "image/png";
        }
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
