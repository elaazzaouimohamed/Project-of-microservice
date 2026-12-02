-- Historical sample order (idempotent: safe to run at every startup).
INSERT IGNORE INTO orders (id, user_id, customer_name, customer_address, customer_city, total, status, created_at)
VALUES ('order-demo-001', 'user-1', 'Demo Customer', '123 Main Street', 'Casablanca', 199, 'DELIVERED', '2026-11-01T10:00:00Z');

INSERT INTO order_items (order_id, product_id, name, price, quantity)
SELECT 'order-demo-001', 2, 'Wireless Mouse', 199, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM order_items WHERE order_id = 'order-demo-001');
