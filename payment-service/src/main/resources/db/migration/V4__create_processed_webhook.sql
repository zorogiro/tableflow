-- Stripe webhooks already handled, written in the transaction of their effects, so that a repeat
-- changes nothing. Rows are never removed: they are the only trace of money that was received and
-- not applied.
CREATE TABLE processed_webhook (
    -- Stripe's identifier of the event.
    event_id           varchar(255) NOT NULL,
    event_type         varchar(100) NOT NULL,
    intent_id          varchar(255) NOT NULL,
    -- What the intent says it pays; empty where its metadata cannot be used. Checked against a
    -- payment only where the outcome is not UNMATCHED.
    restaurant_id      uuid,
    order_id           uuid,
    share_id           uuid,
    -- Received for a success, asked for otherwise.
    amount_minor_units bigint       NOT NULL,
    currency           varchar(3)   NOT NULL,
    outcome            varchar(20)  NOT NULL,
    received_at        timestamptz  NOT NULL,
    CONSTRAINT processed_webhook_pk PRIMARY KEY (event_id),
    CONSTRAINT processed_webhook_ids_not_empty CHECK (event_id <> '' AND intent_id <> ''),
    CONSTRAINT processed_webhook_amount_not_negative CHECK (amount_minor_units >= 0),
    CONSTRAINT processed_webhook_currency_format CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT processed_webhook_outcome_known CHECK (outcome IN
        ('APPLIED', 'NO_CHANGE', 'DECLINE_NOTED', 'AMOUNT_MISMATCH', 'NEEDS_REFUND', 'UNMATCHED')),
    CONSTRAINT processed_webhook_outcome_fits_type CHECK (
        (event_type = 'payment_intent.succeeded'
            AND outcome IN ('APPLIED', 'AMOUNT_MISMATCH', 'NEEDS_REFUND', 'UNMATCHED'))
        OR (event_type = 'payment_intent.canceled'
            AND outcome IN ('APPLIED', 'NO_CHANGE', 'UNMATCHED'))
        OR (event_type = 'payment_intent.payment_failed'
            AND outcome IN ('DECLINE_NOTED', 'UNMATCHED'))),
    -- Money tied to no order could never be refunded to it.
    CONSTRAINT processed_webhook_matched_has_order CHECK
        (outcome = 'UNMATCHED' OR (restaurant_id IS NOT NULL AND order_id IS NOT NULL))
);

-- The success of an intent is recorded once, whatever event identifier announces it. The insert
-- names no conflict target, so a row refused by any unique index counts as already handled: add
-- another unique index only where that stays true.
CREATE UNIQUE INDEX processed_webhook_one_success_per_intent
    ON processed_webhook (intent_id) WHERE event_type = 'payment_intent.succeeded';
