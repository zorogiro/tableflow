-- An event that cannot be published is retried later and later, so that it neither blocks the
-- events of other orders nor fills every batch.
ALTER TABLE outbox_event
    ADD COLUMN attempts integer NOT NULL DEFAULT 0
        CONSTRAINT outbox_event_attempts_not_negative CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at timestamptz;
