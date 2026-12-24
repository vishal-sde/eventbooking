-- V113: event posters uploaded by organizers, stored in the database so they survive redeploys
-- without extra cloud storage. Images are resized in the browser first (typically 100-400 KB).
CREATE TABLE event_images (
    id           BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    uploader_id  BIGINT       NOT NULL,
    content_type VARCHAR(20)  NOT NULL,
    bytes        INT          NOT NULL,
    data         LONGBLOB     NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    INDEX idx_event_images_uploader (uploader_id, created_at)
);
