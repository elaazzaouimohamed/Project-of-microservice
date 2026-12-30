import json
import logging
import os

from kafka import KafkaProducer
from database import get_connection


def relay(stop):
    producer = None
    try:
        while not stop.is_set():
            try:
                if producer is None:
                    producer = KafkaProducer(bootstrap_servers=os.environ["KAFKA_SERVER"], acks="all",
                                             max_block_ms=2500, request_timeout_ms=3000,
                                             value_serializer=lambda value: json.dumps(value).encode())
                with get_connection() as db, db.transaction():
                    if not db.execute("SELECT pg_try_advisory_xact_lock(8083) AS locked").fetchone()["locked"]:
                        stop.wait(0.5)
                        continue
                    row = db.execute("SELECT * FROM stock_outbox ORDER BY id LIMIT 1").fetchone()
                    if row:
                        payload = row["payload"]
                        producer.send("inventory-events", key=str(payload["productId"]).encode(), value=payload).get(4)
                        db.execute("DELETE FROM stock_outbox WHERE id=%s", (row["id"],))
                if not row:
                    stop.wait(0.5)
            except Exception as error:
                logging.warning("Inventory outbox publication delayed: %s", error)
                stop.wait(2)
    finally:
        if producer:
            producer.close(timeout=1)
