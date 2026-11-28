-- payment-service: what each order owes, and the events already consumed.
-- Orders, tables and sessions belong to order-service: only their IDs are kept here.

CREATE TABLE payment (
    id                uuid        NOT NULL,
    restaurant_id     uuid        NOT NULL,
    order_id          uuid        NOT NULL,
    table_id          uuid        NOT NULL,
    -- The sitting: only its customers may pay the order.
    session_id        uuid        NOT NULL,
    total_minor_units bigint      NOT NULL,
    currency          varchar(3)  NOT NULL,
    status            varchar(20) NOT NULL,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    version           bigint      NOT NULL,
    CONSTRAINT payment_pk PRIMARY KEY (id),
    -- One payment per order, whatever is announced twice. Also the index for reading by order.
    CONSTRAINT payment_order_unique UNIQUE (restaurant_id, order_id),
    CONSTRAINT payment_total_positive CHECK (total_minor_units > 0),
    CONSTRAINT payment_currency_format CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT payment_status_known CHECK (status IN
        ('PENDING', 'COMPLETED', 'FAILED', 'CANCELLED', 'REFUNDING', 'REFUNDED'))
);

-- Events already applied, written in the transaction of their effects (common-messaging).
CREATE TABLE processed_event (
    event_id     uuid         NOT NULL,
    event_type   varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL,
    CONSTRAINT processed_event_pk PRIMARY KEY (event_id)
);

-- For removing the records that are past their retention.
CREATE INDEX processed_event_by_time ON processed_event (processed_at);
