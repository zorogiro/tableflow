-- Events waiting to be published, written in the transaction that causes them (ADR 0002). The
-- layout is the one common-messaging expects.
CREATE TABLE outbox_event (
    -- The order in which rows were written; the relay publishes in this order.
    position        bigint       GENERATED ALWAYS AS IDENTITY,
    id              uuid         NOT NULL,
    restaurant_id   uuid         NOT NULL,
    -- The Kafka key: the order the event belongs to.
    aggregate_id    uuid         NOT NULL,
    event_type      varchar(100) NOT NULL,
    event_version   integer      NOT NULL,
    -- The whole envelope.
    payload         jsonb        NOT NULL,
    -- The HTTP request that caused the event, for following it through the logs.
    request_id      varchar(64),
    occurred_at     timestamptz  NOT NULL,
    sent_at         timestamptz,
    -- Failed attempts to publish, and the earliest time of the next one.
    attempts        integer      NOT NULL DEFAULT 0,
    next_attempt_at timestamptz,
    CONSTRAINT outbox_event_pk PRIMARY KEY (position),
    CONSTRAINT outbox_event_id_unique UNIQUE (id),
    CONSTRAINT outbox_event_version_positive CHECK (event_version >= 1),
    CONSTRAINT outbox_event_attempts_not_negative CHECK (attempts >= 0)
);

-- The relay looks only for unsent rows, oldest first, and for the oldest of each order.
CREATE INDEX outbox_event_unsent ON outbox_event (position) WHERE sent_at IS NULL;
CREATE INDEX outbox_event_unsent_by_aggregate
    ON outbox_event (aggregate_id, position) WHERE sent_at IS NULL;

-- For removing published events.
CREATE INDEX outbox_event_sent ON outbox_event (sent_at) WHERE sent_at IS NOT NULL;

-- Every row is inserted, updated and later deleted: vacuum much sooner than the default.
ALTER TABLE outbox_event SET (
    autovacuum_vacuum_scale_factor = 0.02,
    autovacuum_analyze_scale_factor = 0.02);
