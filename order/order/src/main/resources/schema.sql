CREATE TABLE IF NOT EXISTS orders (
    id               VARCHAR(64)    NOT NULL,
    user_id          VARCHAR(64)    NOT NULL,
    customer_name    VARCHAR(255)   NOT NULL,
    customer_address VARCHAR(255)   NOT NULL,
    customer_city    VARCHAR(255)   NOT NULL,
    total            DECIMAL(12,2)  NOT NULL,
    status           VARCHAR(20)    NOT NULL,
    created_at       VARCHAR(32)    NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_orders_user (user_id),
    CONSTRAINT chk_orders_total  CHECK (total >= 0),
    CONSTRAINT chk_orders_status CHECK (status IN ('PENDING_PAYMENT','PAID','SHIPPED','DELIVERED','CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS order_items (
    id         BIGINT         NOT NULL AUTO_INCREMENT,
    order_id   VARCHAR(64)    NOT NULL,
    product_id BIGINT         NOT NULL,
    name       VARCHAR(255)   NOT NULL,
    price      DECIMAL(12,2)  NOT NULL,
    quantity   INT            NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_items_order (order_id),
    CONSTRAINT fk_items_order  FOREIGN KEY (order_id) REFERENCES orders(id),
    CONSTRAINT chk_items_price CHECK (price >= 0),
    CONSTRAINT chk_items_qty   CHECK (quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
