CREATE TABLE IF NOT EXISTS orders (
    id varchar(36) PRIMARY KEY,
    user_id text NOT NULL,
    customer_name text NOT NULL,
    address text NOT NULL,
    city text NOT NULL,
    total numeric NOT NULL CHECK (total >= 0),
    status varchar(20) NOT NULL CHECK (status IN ('PENDING_PAYMENT', 'PAID', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    created_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS orders_user_created_idx ON orders (user_id, created_at DESC);
CREATE TABLE IF NOT EXISTS order_items (
    order_id varchar(36) REFERENCES orders(id),
    line_number integer NOT NULL,
    product_id integer NOT NULL,
    name text NOT NULL,
    price numeric NOT NULL CHECK (price >= 0),
    quantity integer NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (order_id, line_number)
);
CREATE TABLE IF NOT EXISTS order_outbox (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id varchar(36) NOT NULL REFERENCES orders(id),
    payload text NOT NULL
);

CREATE TABLE IF NOT EXISTS order_stock_operations (
    operation_id text PRIMARY KEY,
    order_id varchar(36) NOT NULL,
    action varchar(10) NOT NULL CHECK (action IN ('reserve', 'release')),
    state varchar(12) NOT NULL CHECK (state IN ('IN_PROGRESS', 'CONFIRMED', 'REJECTED', 'UNKNOWN')),
    items jsonb NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
