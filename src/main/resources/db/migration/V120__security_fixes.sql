-- Security fixes (Dec 2026 review)

-- 1. Each sale remembers when its money may be paid out, fixed at the moment of sale, so moving
--    the event date earlier can't release money sooner. Existing rows: event date + 2 days.
ALTER TABLE organizer_earnings ADD COLUMN payable_after DATETIME NULL;
UPDATE organizer_earnings oe JOIN events e ON e.id = oe.event_id
   SET oe.payable_after = DATE_ADD(e.event_date, INTERVAL 2 DAY)
 WHERE oe.type = 'SALE';
UPDATE organizer_earnings SET payable_after = created_at WHERE payable_after IS NULL;
ALTER TABLE organizer_earnings MODIFY COLUMN payable_after DATETIME NOT NULL;

-- 2. A payout keeps an encrypted copy of the bank account that was verified when it was created,
--    so later edits to the organizer's details can't redirect it. Cleared once paid or cancelled.
ALTER TABLE payouts ADD COLUMN destination_encrypted VARCHAR(2048) NULL;

-- 6. Posters must be uploaded to Evently; outside links let organizers track visitors and swap
--    the image after approval.
UPDATE events SET image_url = NULL WHERE image_url IS NOT NULL AND image_url NOT LIKE '/media/%';
