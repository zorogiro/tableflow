-- Events waiting to be published, written in the transaction that causes them (ADR 0002).
CREATE TABLE outbox_event (
    -- The order in which rows were written; the relay publishes in this order.
    position      bigint       GENERATED ALWAYS AS IDENTITY,
    id            uuid         NOT NULL,
    restaurant_id uuid         NOT NULL,
    -- The Kafka key: the order the event belongs to.
    aggregate_id  uuid         NOT NULL,
    event_type    varchar(100) NOT NULL,
    event_version integer      NOT NULL,
    -- The whole envelope.
    payload       jsonb        NOT NULL,
    -- The HTTP request that caused the event, for following it through the logs.
    request_id    varchar(64),
    occurred_at   timestamptz  NOT NULL,
    sent_at       timestamptz,
    CONSTRAINT outbox_event_pk PRIMARY KEY (position),
    CONSTRAINT outbox_event_id_unique UNIQUE (id),
    CONSTRAINT outbox_event_version_positive CHECK (event_version >= 1)
);

-- The relay only ever looks for unsent rows, oldest first.
CREATE INDEX outbox_event_unsent ON outbox_event (position) WHERE sent_at IS NULL;

-- One row per Idempotency-Key a sitting has used to create an order.
CREATE TABLE order_idempotency (
    restaurant_id   uuid        NOT NULL,
    session_id      uuid        NOT NULL,
    idempotency_key varchar(64) NOT NULL,
    request_hash    varchar(64) NOT NULL,
    order_id        uuid        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT order_idempotency_pk PRIMARY KEY (restaurant_id, session_id, idempotency_key),
    CONSTRAINT order_idempotency_order_fk FOREIGN KEY (order_id) REFERENCES orders (id)
);

CREATE INDEX order_idempotency_by_order ON order_idempotency (order_id);
