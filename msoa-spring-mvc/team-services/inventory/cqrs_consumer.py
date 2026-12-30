import os
import json
from kafka import KafkaConsumer
from database import get_connection

consumer = KafkaConsumer(
    "inventory-events",
    bootstrap_servers=os.getenv(
        "KAFKA_SERVER", "localhost:9092"
    ),
    group_id="inventory-dashboard-v1",
    auto_offset_reset="earliest",
    enable_auto_commit=False,
    value_deserializer=lambda x: json.loads(
        x.decode("utf-8")
    )
)

print("CQRS Consumer started", flush=True)

for message in consumer:
    event = message.value

    if event["eventType"] in [
        "StockReserved", "StockReleased"
    ]:
        product_id = event["productId"]

        connection = get_connection()

        try:
            with connection.transaction():
                connection.execute("""
                    INSERT INTO inventory_dashboard
                        (product_id, quantity, updated_at)
                    SELECT product_id, quantity, updated_at
                    FROM stock
                    WHERE product_id = %s
                    ON CONFLICT (product_id)
                    DO UPDATE SET
                        quantity = EXCLUDED.quantity,
                        updated_at = EXCLUDED.updated_at
                """, (product_id,))

            print("Dashboard updated:", product_id, flush=True)

        finally:
            connection.close()

    consumer.commit()
    