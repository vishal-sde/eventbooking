CREATE TABLE processed_webhooks (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    provider    VARCHAR(20)  NOT NULL,
    event_id    VARCHAR(100) NOT NULL,
    event_type  VARCHAR(50)  NOT NULL,
    received_at DATETIME(6)  NOT NULL,
    CONSTRAINT uk_processed_webhooks UNIQUE (provider, event_id)
);