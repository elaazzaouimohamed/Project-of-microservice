CREATE TABLE IF NOT EXISTS dashboard_events (event_id VARCHAR(64) PRIMARY KEY);
CREATE TABLE IF NOT EXISTS dashboard_shipments (
    order_id VARCHAR(64) PRIMARY KEY,
    status VARCHAR(20) NOT NULL,
    version INTEGER NOT NULL,
    occurred_at VARCHAR(32) NOT NULL
);
