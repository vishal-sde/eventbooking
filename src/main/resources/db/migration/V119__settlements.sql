-- V119: organizer settlements.

-- Razorpay's fee for each payment (including its GST), read from Razorpay after capture.
ALTER TABLE payments ADD COLUMN gateway_fee DECIMAL(12,2) NULL;

-- Per-organizer commission override in basis points (250 = 2.5%). NULL = the platform default.
ALTER TABLE users ADD COLUMN commission_bps INT NULL;

-- Where an organizer is paid. Account numbers, UPI ids and PAN are AES-GCM encrypted;
-- only masked copies are stored in clear for display.
CREATE TABLE organizer_payout_profiles (
    id                    BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id               BIGINT       NOT NULL,
    legal_name            VARCHAR(120) NOT NULL,
    pan_encrypted         VARCHAR(255) NOT NULL,
    pan_masked            VARCHAR(16)  NOT NULL,
    method                VARCHAR(10)  NOT NULL,          -- BANK or UPI
    account_holder        VARCHAR(120) NULL,
    account_encrypted     VARCHAR(255) NULL,
    account_masked        VARCHAR(32)  NULL,
    ifsc                  VARCHAR(11)  NULL,
    upi_encrypted         VARCHAR(512) NULL,
    upi_masked            VARCHAR(64)  NULL,
    status                VARCHAR(20)  NOT NULL,          -- PENDING_REVIEW, VERIFIED, REJECTED
    rejection_reason      VARCHAR(255) NULL,
    submitted_at          DATETIME(6)  NOT NULL,
    reviewed_at           DATETIME(6)  NULL,
    reviewed_by           BIGINT       NULL,
    UNIQUE KEY uk_payout_profiles_user (user_id),
    INDEX idx_payout_profiles_status (status),
    CONSTRAINT fk_payout_profiles_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- One payout = one transfer to one organizer, covering a set of ledger entries.
CREATE TABLE payouts (
    id                    BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    organizer_id          BIGINT        NOT NULL,
    amount                DECIMAL(12,2) NOT NULL,
    currency              VARCHAR(3)    NOT NULL,
    entry_count           INT           NOT NULL,
    status                VARCHAR(20)   NOT NULL,         -- PENDING, PAID, CANCELLED
    destination_masked    VARCHAR(80)   NOT NULL,
    reference             VARCHAR(100)  NULL,             -- bank UTR / transfer reference
    notes                 VARCHAR(255)  NULL,
    created_by            BIGINT        NOT NULL,
    created_at            DATETIME(6)   NOT NULL,
    paid_at               DATETIME(6)   NULL,
    cancelled_at          DATETIME(6)   NULL,
    INDEX idx_payouts_organizer (organizer_id, created_at),
    INDEX idx_payouts_status (status)
);

-- The organizer ledger. A SALE when a paid booking is confirmed; a REVERSAL when it is refunded.
-- net = gross - gateway_fee - commission (all negative on a reversal).
CREATE TABLE organizer_earnings (
    id                    BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    organizer_id          BIGINT        NOT NULL,
    event_id              BIGINT        NOT NULL,
    booking_id            BIGINT        NOT NULL,
    payment_id            BIGINT        NOT NULL,
    type                  VARCHAR(10)   NOT NULL,         -- SALE or REVERSAL
    gross                 DECIMAL(12,2) NOT NULL,
    gateway_fee           DECIMAL(12,2) NOT NULL,
    commission            DECIMAL(12,2) NOT NULL,
    commission_bps        INT           NOT NULL,
    net                   DECIMAL(12,2) NOT NULL,
    currency              VARCHAR(3)    NOT NULL,
    created_at            DATETIME(6)   NOT NULL,
    payout_id             BIGINT        NULL,
    UNIQUE KEY uk_earnings_payment_type (payment_id, type),
    INDEX idx_earnings_organizer (organizer_id, payout_id),
    INDEX idx_earnings_event (event_id),
    CONSTRAINT fk_earnings_payout FOREIGN KEY (payout_id) REFERENCES payouts (id)
);
