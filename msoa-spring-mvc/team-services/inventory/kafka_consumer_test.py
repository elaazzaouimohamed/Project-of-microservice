
import json
from kafka import KafkaConsumer

consumer = KafkaConsumer(
    "inventory-events",
    bootstrap_servers="localhost:9092",
    auto_offset_reset="earliest",
    enable_auto_commit=True,
    value_deserializer=lambda value: json.loads(value.decode("utf-8"))
)

print("Waiting for Inventory events...")

for message in consumer:
    print("Event received:", message.value)
