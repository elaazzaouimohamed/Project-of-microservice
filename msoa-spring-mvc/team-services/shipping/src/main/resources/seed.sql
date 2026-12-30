-- Historical sample shipment matching Orders seed order-demo-001 (idempotent).
INSERT INTO shipments (
    id, order_id, recipient_name, address, city, tracking_number, status, created_at, updated_at
) VALUES (
    'shipment-demo-001',
    'order-demo-001',
    'Demo Customer',
    '123 Main Street',
    'Casablanca',
    'MSOA-DEMO0001',
    'DELIVERED',
    '2026-11-01T10:30:00.000Z',
    '2026-11-02T14:00:00.000Z'
) ON CONFLICT DO NOTHING;
