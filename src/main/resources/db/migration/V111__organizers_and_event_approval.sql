-- V111: organizers can publish their own events, subject to admin approval.
--
-- organizer_id: some databases already have this column (an older "event organizer" feature,
-- see V102), others never did. Add it only when missing so this migration is safe everywhere.
-- Existing events have no organizer (platform-created) and are grandfathered in as APPROVED.

SET @has_organizer := (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'events' AND column_name = 'organizer_id'
);
SET @sql := IF(@has_organizer = 0,
    'ALTER TABLE events ADD COLUMN organizer_id BIGINT NULL',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE events
    ADD COLUMN approval_status  VARCHAR(20)  NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN rejection_reason VARCHAR(500) NULL;

CREATE INDEX idx_events_approval ON events (approval_status);
CREATE INDEX idx_events_organizer ON events (organizer_id);
