
from kafka.admin import KafkaAdminClient, NewTopic

admin = KafkaAdminClient(
    bootstrap_servers="localhost:9092",
    client_id="inventory-admin"
)

topic = NewTopic(
    name="inventory-events",
    num_partitions=1,
    replication_factor=1
)

try:
    admin.create_topics([topic])
    print("Topic inventory-events created successfully!")
except Exception as error:
    print("Topic creation:", error)
finally:
    admin.close()
