-- V112: door check-in. A booking is admitted once; checked_in_by is the organizer/admin who scanned it.
ALTER TABLE bookings
    ADD COLUMN checked_in_at DATETIME(6) NULL,
    ADD COLUMN checked_in_by BIGINT      NULL;

-- Attendee lists and check-in counts are per event and status.
CREATE INDEX idx_bookings_event_status ON bookings (event_id, status);
