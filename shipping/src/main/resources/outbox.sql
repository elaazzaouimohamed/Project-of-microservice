CREATE TABLE IF NOT EXISTS shipment_event_outbox (
    seq      BIGINT      NOT NULL AUTO_INCREMENT,
    order_id VARCHAR(64) NOT NULL,
    payload  TEXT        NOT NULL,
    PRIMARY KEY (seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
