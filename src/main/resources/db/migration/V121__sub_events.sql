-- Sub-events: one fest (the event) with several competitions or sessions, each with its own
-- seats and price. An event without rows here works exactly as before.
CREATE TABLE event_sessions (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id        BIGINT        NOT NULL,
    name            VARCHAR(120)  NOT NULL,
    description     VARCHAR(500)  NULL,
    price           DECIMAL(12,2) NOT NULL DEFAULT 0,
    total_seats     INT           NOT NULL,
    available_seats INT           NOT NULL,
    starts_at       DATETIME      NULL,
    position        INT           NOT NULL DEFAULT 0,
    CONSTRAINT fk_event_sessions_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT chk_event_sessions_seats CHECK (available_seats >= 0 AND available_seats <= total_seats),
    INDEX idx_event_sessions_event (event_id, position)
);

-- Which sub-events a booking includes. A sub-event with bookings can't be deleted (no cascade).
CREATE TABLE booking_sessions (
    booking_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    PRIMARY KEY (booking_id, session_id),
    CONSTRAINT fk_booking_sessions_booking FOREIGN KEY (booking_id) REFERENCES bookings (id) ON DELETE CASCADE,
    CONSTRAINT fk_booking_sessions_session FOREIGN KEY (session_id) REFERENCES event_sessions (id),
    INDEX idx_booking_sessions_session (session_id)
);

-- The chosen sub-events' names, kept on the booking for tickets, emails and exports.
ALTER TABLE bookings ADD COLUMN session_names VARCHAR(1000) NULL;
