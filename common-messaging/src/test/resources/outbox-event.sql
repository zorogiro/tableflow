CREATE TABLE IF NOT EXISTS outbox_event (
    position        bigint       GENERATED ALWAYS AS IDENTITY,
    id              uuid         NOT NULL,
    restaurant_id   uuid         NOT NULL,
    aggregate_id    uuid         NOT NULL,
    event_type      varchar(100) NOT NULL,
    event_version   integer      NOT NULL,
    payload         jsonb        NOT NULL,
    request_id      varchar(64),
    occurred_at     timestamptz  NOT NULL,
    sent_at         timestamptz,
    attempts        integer      NOT NULL DEFAULT 0
        CONSTRAINT outbox_event_attempts_not_negative CHECK (attempts >= 0),
    next_attempt_at timestamptz,
    CONSTRAINT outbox_event_pk PRIMARY KEY (position),
    CONSTRAINT outbox_event_id_unique UNIQUE (id),
    CONSTRAINT outbox_event_version_positive CHECK (event_version >= 1)
);

CREATE INDEX IF NOT EXISTS outbox_event_unsent ON outbox_event (position) WHERE sent_at IS NULL;
CREATE INDEX IF NOT EXISTS outbox_event_unsent_by_aggregate
    ON outbox_event (aggregate_id, position) WHERE sent_at IS NULL;
CREATE INDEX IF NOT EXISTS outbox_event_sent ON outbox_event (sent_at) WHERE sent_at IS NOT NULL;
