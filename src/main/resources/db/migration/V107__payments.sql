CREATE TABLE payments (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_id          BIGINT        NOT NULL,
    provider            VARCHAR(20)   NOT NULL,
    provider_order_id   VARCHAR(100)  NOT NULL,
    provider_payment_id VARCHAR(100)  NULL,
    amount              DECIMAL(12,2) NOT NULL,
    currency            VARCHAR(3)    NOT NULL,
    status              VARCHAR(20)   NOT NULL,
    failure_reason      VARCHAR(255)  NULL,
    created_at          DATETIME(6)   NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    CONSTRAINT uk_payments_order   UNIQUE (provider_order_id),
    CONSTRAINT uk_payments_payment UNIQUE (provider_payment_id),
    CONSTRAINT fk_payments_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
);
CREATE INDEX idx_payments_booking ON payments (booking_id);