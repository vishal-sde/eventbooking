-- The name shown as "Hosted by ..." on an organizer's events, e.g. "GDG Pune".
-- Empty means the organizer's own name is shown.
ALTER TABLE users ADD COLUMN host_name VARCHAR(80) NULL;
