-- The statuses of a payment are those of the payment rules: PENDING, then SUCCEEDED, FAILED or
-- EXPIRED, and after success REFUND_PENDING, then REFUNDED. V1 named some of them differently;
-- no payment was ever stored with those names.
ALTER TABLE payment
    DROP CONSTRAINT payment_status_known,
    ADD CONSTRAINT payment_status_known CHECK (status IN
        ('PENDING', 'SUCCEEDED', 'FAILED', 'EXPIRED', 'REFUND_PENDING', 'REFUNDED'));
