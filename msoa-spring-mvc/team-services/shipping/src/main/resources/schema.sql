CREATE TABLE IF NOT EXISTS shipments (
    id              VARCHAR(64)  NOT NULL,
    order_id        VARCHAR(64)  NOT NULL,
    recipient_name  VARCHAR(255) NOT NULL,
    address         VARCHAR(255) NOT NULL,
    city            VARCHAR(255) NOT NULL,
    tracking_number VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    created_at      VARCHAR(32)  NOT NULL,
    updated_at      VARCHAR(32)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_shipments_order UNIQUE (order_id),
    CONSTRAINT uk_shipments_tracking UNIQUE (tracking_number),
    CONSTRAINT chk_shipments_status CHECK (status IN ('PREPARING','SHIPPED','IN_TRANSIT','DELIVERED','CANCELLED'))
);

CREATE TABLE IF NOT EXISTS processed_messages (
    message_id   VARCHAR(64) NOT NULL,
    order_id     VARCHAR(64) NOT NULL,
    processed_at VARCHAR(32) NOT NULL,
    PRIMARY KEY (message_id)
);

CREATE TABLE IF NOT EXISTS shipment_orders (
    order_id VARCHAR(64) PRIMARY KEY,
    cancelled BOOLEAN NOT NULL DEFAULT FALSE
);
