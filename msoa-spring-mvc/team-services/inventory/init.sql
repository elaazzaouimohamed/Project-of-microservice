CREATE TABLE IF NOT EXISTS stock (
    product_id INTEGER PRIMARY KEY,
    quantity INTEGER NOT NULL CHECK (quantity >= 0),
    updated_at TEXT
);

INSERT INTO stock (product_id, quantity, updated_at)
VALUES
    (1, 11, CURRENT_TIMESTAMP::TEXT),
    (2, 25, CURRENT_TIMESTAMP::TEXT),
    (3, 15, CURRENT_TIMESTAMP::TEXT),
    (4, 18, CURRENT_TIMESTAMP::TEXT),
    (5, 8, CURRENT_TIMESTAMP::TEXT),
    (6, 20, CURRENT_TIMESTAMP::TEXT)
ON CONFLICT (product_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS inventory_dashboard (
    product_id INTEGER PRIMARY KEY,
    quantity INTEGER NOT NULL,
    updated_at TEXT
);

INSERT INTO inventory_dashboard
SELECT product_id, quantity, updated_at FROM stock
ON CONFLICT (product_id) DO NOTHING;
