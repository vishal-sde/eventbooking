-- V116: shortlisting and registration deadlines.
-- requires_approval: registrations wait as APPLIED (holding no seat) until the organizer approves.
-- registration_deadline: optional; no new registrations after it.
ALTER TABLE events
    ADD COLUMN requires_approval     BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN registration_deadline DATETIME(6) NULL;
