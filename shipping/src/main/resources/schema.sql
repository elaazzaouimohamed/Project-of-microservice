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
    UNIQUE KEY uk_shipments_order (order_id),
    UNIQUE KEY uk_shipments_tracking (tracking_number),
    CONSTRAINT chk_shipments_status CHECK (status IN ('PREPARING','SHIPPED','IN_TRANSIT','DELIVERED','CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS processed_messages (
    message_id   VARCHAR(64) NOT NULL,
    order_id     VARCHAR(64) NOT NULL,
    processed_at VARCHAR(32) NOT NULL,
    PRIMARY KEY (message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
