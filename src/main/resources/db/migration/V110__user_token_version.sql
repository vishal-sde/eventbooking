-- Incremented whenever a user's credentials change (password reset/change). Login tokens carry
-- the version they were issued with and are rejected once it no longer matches, so a password
-- reset actually logs out whoever had the old password.
ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0;
