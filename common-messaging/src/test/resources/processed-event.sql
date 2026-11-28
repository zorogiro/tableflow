CREATE TABLE IF NOT EXISTS processed_event (
    event_id     uuid         NOT NULL,
    event_type   varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL,
    CONSTRAINT processed_event_pk PRIMARY KEY (event_id)
);

CREATE INDEX IF NOT EXISTS processed_event_by_time ON processed_event (processed_at);
