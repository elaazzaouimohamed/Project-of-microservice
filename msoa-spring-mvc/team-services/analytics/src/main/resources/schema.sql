CREATE TABLE IF NOT EXISTS events (
    event_id varchar(64) PRIMARY KEY,
    topic varchar(50) NOT NULL,
    type varchar(50) NOT NULL,
    order_id varchar(64) NOT NULL,
    occurred_at timestamptz NOT NULL,
    payload jsonb NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_events_order ON events(order_id);
CREATE INDEX IF NOT EXISTS idx_events_type ON events(type);
CREATE INDEX IF NOT EXISTS idx_events_recent ON events(occurred_at DESC, event_id DESC);
CREATE TABLE IF NOT EXISTS kpi_daily (
    day date PRIMARY KEY,
    orders_created bigint NOT NULL,
    orders_paid bigint NOT NULL,
    orders_cancelled bigint NOT NULL,
    revenue numeric(24,2) NOT NULL
);
CREATE TABLE IF NOT EXISTS rejected_events (
    topic varchar(50) NOT NULL,
    partition_id int NOT NULL,
    record_offset bigint NOT NULL,
    reason varchar(120) NOT NULL,
    PRIMARY KEY(topic, partition_id, record_offset)
);
