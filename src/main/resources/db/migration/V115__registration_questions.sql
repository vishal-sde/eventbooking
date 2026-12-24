-- V115: organizer-defined registration questions (JSON on the event) and the answers (JSON on the booking).
ALTER TABLE events   ADD COLUMN registration_questions TEXT NULL;
ALTER TABLE bookings ADD COLUMN answers                TEXT NULL;
