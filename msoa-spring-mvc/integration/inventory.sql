CREATE TABLE IF NOT EXISTS stock (
    product_id integer PRIMARY KEY,
    quantity integer NOT NULL CHECK (quantity >= 0),
    updated_at text
);
INSERT INTO stock VALUES (1, 11, CURRENT_TIMESTAMP::text), (2, 25, CURRENT_TIMESTAMP::text),
    (3, 15, CURRENT_TIMESTAMP::text), (4, 18, CURRENT_TIMESTAMP::text),
    (5, 8, CURRENT_TIMESTAMP::text), (6, 20, CURRENT_TIMESTAMP::text)
ON CONFLICT (product_id) DO NOTHING;
CREATE TABLE IF NOT EXISTS inventory_dashboard (
    product_id integer PRIMARY KEY,
    quantity integer NOT NULL,
    updated_at text
);
INSERT INTO inventory_dashboard SELECT * FROM stock ON CONFLICT (product_id) DO NOTHING;
