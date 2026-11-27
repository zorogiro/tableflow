-- order-service: restaurants, tables, sessions, menu and orders.
-- Every tenant table carries restaurant_id, and references include it, so the database itself
-- refuses a row that points into another restaurant. References also carry the currency, so a
-- restaurant never holds amounts in two currencies.

CREATE TABLE restaurant (
    id         uuid         NOT NULL,
    name       varchar(120) NOT NULL,
    currency   varchar(3)   NOT NULL,
    created_at timestamptz  NOT NULL,
    version    bigint       NOT NULL,
    CONSTRAINT restaurant_pk PRIMARY KEY (id),
    CONSTRAINT restaurant_currency_unique UNIQUE (id, currency),
    CONSTRAINT restaurant_name_not_blank CHECK (name ~ '\S'),
    CONSTRAINT restaurant_currency_format CHECK (currency ~ '^[A-Z]{3}$')
);

CREATE TABLE dining_table (
    id            uuid        NOT NULL,
    restaurant_id uuid        NOT NULL,
    label         varchar(40) NOT NULL,
    version       bigint      NOT NULL,
    CONSTRAINT dining_table_pk PRIMARY KEY (id),
    CONSTRAINT dining_table_restaurant_fk FOREIGN KEY (restaurant_id) REFERENCES restaurant (id),
    CONSTRAINT dining_table_label_unique UNIQUE (restaurant_id, label),
    CONSTRAINT dining_table_tenant_unique UNIQUE (id, restaurant_id),
    CONSTRAINT dining_table_label_not_blank CHECK (label ~ '\S')
);

CREATE TABLE menu_item (
    id             uuid           NOT NULL,
    restaurant_id  uuid           NOT NULL,
    name           varchar(120)   NOT NULL,
    description    varchar(500),
    category       varchar(60)    NOT NULL,
    price_amount   numeric(12, 2) NOT NULL,
    price_currency varchar(3)     NOT NULL,
    station        varchar(20)    NOT NULL,
    available      boolean        NOT NULL,
    version        bigint         NOT NULL,
    CONSTRAINT menu_item_pk PRIMARY KEY (id),
    CONSTRAINT menu_item_restaurant_fk FOREIGN KEY (restaurant_id, price_currency)
        REFERENCES restaurant (id, currency),
    CONSTRAINT menu_item_tenant_unique UNIQUE (id, restaurant_id),
    CONSTRAINT menu_item_name_not_blank CHECK (name ~ '\S'),
    CONSTRAINT menu_item_category_not_blank CHECK (category ~ '\S'),
    CONSTRAINT menu_item_price_not_negative CHECK (price_amount >= 0),
    CONSTRAINT menu_item_station_known CHECK (station IN ('KITCHEN', 'BAR', 'PASTRY'))
);

-- The menu is listed per restaurant, grouped by category.
CREATE INDEX menu_item_by_category ON menu_item (restaurant_id, category, name, id);

CREATE TABLE table_session (
    id            uuid        NOT NULL,
    restaurant_id uuid        NOT NULL,
    table_id      uuid        NOT NULL,
    opened_at     timestamptz NOT NULL,
    closed_at     timestamptz,
    version       bigint      NOT NULL,
    CONSTRAINT table_session_pk PRIMARY KEY (id),
    CONSTRAINT table_session_table_fk FOREIGN KEY (table_id, restaurant_id)
        REFERENCES dining_table (id, restaurant_id),
    CONSTRAINT table_session_tenant_unique UNIQUE (id, table_id, restaurant_id),
    CONSTRAINT table_session_closed_after_opened CHECK (closed_at IS NULL OR closed_at >= opened_at)
);

-- A table has at most one open session, even under concurrent requests.
CREATE UNIQUE INDEX table_session_one_open_per_table
    ON table_session (restaurant_id, table_id) WHERE closed_at IS NULL;

CREATE INDEX table_session_by_table ON table_session (restaurant_id, table_id);

CREATE TABLE orders (
    id                  uuid           NOT NULL,
    restaurant_id       uuid           NOT NULL,
    table_id            uuid           NOT NULL,
    session_id          uuid           NOT NULL,
    status              varchar(20)    NOT NULL,
    cancellation_reason varchar(30),
    total_amount        numeric(12, 2) NOT NULL,
    total_currency      varchar(3)     NOT NULL,
    created_at          timestamptz    NOT NULL,
    updated_at          timestamptz    NOT NULL,
    version             bigint         NOT NULL,
    CONSTRAINT orders_pk PRIMARY KEY (id),
    -- An order belongs to the table and restaurant of its session.
    CONSTRAINT orders_session_fk FOREIGN KEY (session_id, table_id, restaurant_id)
        REFERENCES table_session (id, table_id, restaurant_id),
    CONSTRAINT orders_restaurant_currency_fk FOREIGN KEY (restaurant_id, total_currency)
        REFERENCES restaurant (id, currency),
    CONSTRAINT orders_tenant_unique UNIQUE (id, restaurant_id, total_currency),
    CONSTRAINT orders_status_known CHECK (
        status IN ('AWAITING_PAYMENT', 'PAID', 'ACCEPTED', 'READY', 'REJECTED', 'CANCELLED')),
    CONSTRAINT orders_reason_known CHECK (
        cancellation_reason IN
            ('CANCELLED_BEFORE_PAYMENT', 'PAYMENT_FAILED', 'REJECTED_AND_REFUNDED')),
    CONSTRAINT orders_reason_exactly_when_cancelled CHECK (
        (status = 'CANCELLED') = (cancellation_reason IS NOT NULL)),
    -- An order nobody can pay would wait for payment forever.
    CONSTRAINT orders_total_positive CHECK (total_amount > 0)
);

-- Orders of a session, oldest first; also serves the foreign key to the session.
CREATE INDEX orders_by_session ON orders (restaurant_id, session_id, created_at, id);

CREATE TABLE order_line (
    id                  uuid           NOT NULL,
    restaurant_id       uuid           NOT NULL,
    order_id            uuid           NOT NULL,
    line_number         integer        NOT NULL,
    menu_item_id        uuid           NOT NULL,
    item_name           varchar(120)   NOT NULL,
    unit_price_amount   numeric(12, 2) NOT NULL,
    unit_price_currency varchar(3)     NOT NULL,
    quantity            integer        NOT NULL,
    station             varchar(20)    NOT NULL,
    CONSTRAINT order_line_pk PRIMARY KEY (id),
    CONSTRAINT order_line_order_fk FOREIGN KEY (order_id, restaurant_id, unit_price_currency)
        REFERENCES orders (id, restaurant_id, total_currency),
    CONSTRAINT order_line_menu_item_fk FOREIGN KEY (menu_item_id, restaurant_id)
        REFERENCES menu_item (id, restaurant_id),
    -- Also the index that loads the lines of an order.
    CONSTRAINT order_line_number_unique UNIQUE (order_id, line_number),
    CONSTRAINT order_line_number_in_range CHECK (line_number BETWEEN 1 AND 50),
    CONSTRAINT order_line_item_name_not_blank CHECK (item_name ~ '\S'),
    CONSTRAINT order_line_quantity_in_range CHECK (quantity BETWEEN 1 AND 99),
    CONSTRAINT order_line_price_not_negative CHECK (unit_price_amount >= 0),
    CONSTRAINT order_line_station_known CHECK (station IN ('KITCHEN', 'BAR', 'PASTRY'))
);

CREATE INDEX order_line_by_menu_item ON order_line (restaurant_id, menu_item_id);
