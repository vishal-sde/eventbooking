-- V114: remember which bookings got their "event coming up" reminder email.
ALTER TABLE bookings ADD COLUMN reminder_sent_at DATETIME(6) NULL;
