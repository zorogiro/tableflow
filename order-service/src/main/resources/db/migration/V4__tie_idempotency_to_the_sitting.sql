-- An idempotency record must point at an order of its own restaurant and sitting, and an order is
-- created by exactly one key.
ALTER TABLE orders
    ADD CONSTRAINT orders_session_scope_unique UNIQUE (id, session_id, restaurant_id);

ALTER TABLE order_idempotency
    DROP CONSTRAINT order_idempotency_order_fk;

ALTER TABLE order_idempotency
    ADD CONSTRAINT order_idempotency_order_fk FOREIGN KEY (order_id, session_id, restaurant_id)
        REFERENCES orders (id, session_id, restaurant_id);

DROP INDEX order_idempotency_by_order;

CREATE UNIQUE INDEX order_idempotency_one_per_order ON order_idempotency (order_id);
