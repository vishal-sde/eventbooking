-- V117: volunteer door links. Only a SHA-256 hash of each link's secret is stored.
CREATE TABLE event_door_links (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id    BIGINT       NOT NULL,
    token_hash  CHAR(64)     NOT NULL,
    label       VARCHAR(60)  NOT NULL,
    created_by  BIGINT       NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    revoked_at  DATETIME(6)  NULL,
    UNIQUE KEY uk_door_links_token (token_hash),
    INDEX idx_door_links_event (event_id)
);
