-- The relay takes, for each order, only its oldest unsent event.
CREATE INDEX outbox_event_unsent_by_aggregate
    ON outbox_event (aggregate_id, position) WHERE sent_at IS NULL;

-- Clean-up of published events and old idempotency records.
CREATE INDEX outbox_event_sent ON outbox_event (sent_at) WHERE sent_at IS NOT NULL;
CREATE INDEX order_idempotency_by_created_at ON order_idempotency (created_at);

-- Every row is inserted, updated and later deleted: vacuum much sooner than the default.
ALTER TABLE outbox_event SET (
    autovacuum_vacuum_scale_factor = 0.02,
    autovacuum_analyze_scale_factor = 0.02);
