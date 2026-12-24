-- Certificates. Per event the organizer chooses who gets a participation certificate:
-- OFF (default), EVERYONE (all confirmed registrations) or CHECKED_IN (only people admitted at the door).
ALTER TABLE events
    ADD COLUMN certificates          VARCHAR(20)  NOT NULL DEFAULT 'OFF',
    ADD COLUMN certificate_signatory VARCHAR(120) NULL;

-- Public ID of a booking's participation certificate, set the first time it is issued.
-- Anyone with the ID can check the certificate at /c/{code}.
ALTER TABLE bookings ADD COLUMN certificate_code VARCHAR(10) NULL;
CREATE UNIQUE INDEX uq_bookings_certificate_code ON bookings (certificate_code);

-- Winners and other awards: each one is its own certificate with its own ID.
CREATE TABLE awards (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id    BIGINT       NOT NULL,
    booking_id  BIGINT       NOT NULL,
    title       VARCHAR(120) NOT NULL,
    code        VARCHAR(10)  NOT NULL,
    created_by  BIGINT       NULL,
    created_at  DATETIME(6)  NOT NULL,
    CONSTRAINT fk_awards_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_awards_booking FOREIGN KEY (booking_id) REFERENCES bookings (id) ON DELETE CASCADE,
    CONSTRAINT uq_awards_code UNIQUE (code),
    CONSTRAINT uq_awards_booking_title UNIQUE (booking_id, title),
    INDEX idx_awards_event (event_id)
);
