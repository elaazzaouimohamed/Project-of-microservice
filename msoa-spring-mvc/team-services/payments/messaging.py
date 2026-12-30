"""Durable RabbitMQ and Kafka relays for Payments."""

import asyncio
import json
import logging
from storage import Postgres, transaction
import threading
from datetime import datetime, timezone

logger = logging.getLogger(__name__)


def utc_now():
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def ensure_outbox_tables(db):
    identity = "BIGSERIAL PRIMARY KEY" if isinstance(db, Postgres) else "INTEGER PRIMARY KEY AUTOINCREMENT"
    db.execute(f"""
        CREATE TABLE IF NOT EXISTS rabbit_outbox (
            id {identity},
            message_id TEXT NOT NULL UNIQUE,
            order_id TEXT NOT NULL,
            payload TEXT NOT NULL,
            created_at TEXT NOT NULL,
            published_at TEXT
        )
    """)
    db.execute("CREATE INDEX IF NOT EXISTS idx_rabbit_outbox_pending ON rabbit_outbox(published_at, id)")
    db.execute(f"""
        CREATE TABLE IF NOT EXISTS kafka_outbox (
            id {identity},
            event_id TEXT NOT NULL UNIQUE,
            order_id TEXT NOT NULL,
            payload TEXT NOT NULL,
            created_at TEXT NOT NULL,
            published_at TEXT
        )
    """)
    db.execute("CREATE INDEX IF NOT EXISTS idx_kafka_outbox_pending ON kafka_outbox(published_at, id)")


def pending_rows(database, table, limit=25):
    with transaction(database) as db:
        return [dict(row) for row in db.execute(
            f"SELECT * FROM {table} WHERE published_at IS NULL ORDER BY id LIMIT ?", (limit,)
        )]


def mark_published(database, table, row_id):
    with transaction(database) as db:
        db.execute(f"UPDATE {table} SET published_at = ? WHERE id = ? AND published_at IS NULL",
                   (utc_now(), row_id))


def publish_rabbit_batch(database, rabbitmq_url):
    rows = pending_rows(database, "rabbit_outbox")
    if not rows:
        return 0
    import pika

    connection = pika.BlockingConnection(pika.URLParameters(rabbitmq_url))
    try:
        channel = connection.channel()
        channel.queue_declare(queue="shipping_requests", durable=True, exclusive=False, auto_delete=False)
        channel.confirm_delivery()
        sent = 0
        for row in rows:
            confirmed = channel.basic_publish(
                exchange="",
                routing_key="shipping_requests",
                body=row["payload"].encode("utf-8"),
                properties=pika.BasicProperties(
                    content_type="application/json",
                    delivery_mode=2,
                    message_id=row["message_id"],
                ),
                mandatory=True,
            )
            if confirmed is False:
                raise RuntimeError("RabbitMQ did not confirm ShipmentRequested.")
            mark_published(database, "rabbit_outbox", row["id"])
            sent += 1
        return sent
    finally:
        connection.close()


def publish_kafka_batch(database, bootstrap_servers):
    rows = pending_rows(database, "kafka_outbox")
    if not rows:
        return 0
    from kafka import KafkaProducer

    servers = [item.strip() for item in bootstrap_servers.split(",") if item.strip()]
    producer = KafkaProducer(
        bootstrap_servers=servers,
        acks="all",
        retries=5,
        key_serializer=lambda value: value.encode("utf-8"),
        value_serializer=lambda value: json.dumps(value, ensure_ascii=False).encode("utf-8"),
    )
    try:
        futures = []
        for row in rows:
            payload = json.loads(row["payload"])
            futures.append((row, producer.send("payments", key=row["order_id"], value=payload)))
        for row, future in futures:
            future.get(timeout=15)
            mark_published(database, "kafka_outbox", row["id"])
        return len(futures)
    finally:
        producer.close(timeout=10)


def deliver(database, lock_id, operation, args):
    # One publisher per destination across all Pods. Consumers still deduplicate replays.
    if isinstance(database, str) and database.startswith(("postgres://", "postgresql://")):
        with transaction(database) as db:
            if db.execute("SELECT pg_try_advisory_xact_lock(?) AS acquired", (lock_id,)).fetchone()["acquired"]:
                operation(*args)
    else:
        operation(*args)


async def outbox_relay_loop(database, rabbitmq_url, kafka_bootstrap_servers, notify_declines):
    async def relay(lock_id, name, operation, args):
        while True:
            try:
                await asyncio.to_thread(deliver, database, lock_id, operation, args)
            except asyncio.CancelledError:
                raise
            except Exception:
                logger.warning("%s outbox delivery is pending; it will be retried.", name, exc_info=True)
                await asyncio.sleep(5)
            else:
                await asyncio.sleep(2)

    await asyncio.gather(
        relay(80851, "RabbitMQ", publish_rabbit_batch, (database, rabbitmq_url)),
        relay(80852, "Kafka", publish_kafka_batch, (database, kafka_bootstrap_servers)),
        relay(80853, "Orders", notify_declines, ()),
    )


def cancel_payment(db, order_id):
    if isinstance(db, Postgres):
        db.execute("SELECT id FROM payments WHERE order_id = ? FOR UPDATE", (order_id,))
    row = db.execute("UPDATE payments SET status = 'REFUNDED' "
                     "WHERE order_id = ? AND status = 'SUCCESS' RETURNING id, amount, method",
                     (order_id,)).fetchone()
    db.execute("INSERT INTO cancellations VALUES (?, ?) ON CONFLICT DO NOTHING", (order_id, utc_now()))
    if row:
        from uuid import uuid4
        event = dict(eventId=str(uuid4()), orderId=order_id, paymentId=row["id"],
                     occurredAt=utc_now(), type="PaymentRefunded", amount=float(row["amount"]),
                     method=row["method"])
        db.execute("INSERT INTO kafka_outbox(event_id, order_id, payload, created_at) VALUES (?, ?, ?, ?)",
                   (event["eventId"], order_id, json.dumps(event), event["occurredAt"]))
    return row is not None


def order_cancelled_consumer(database, bootstrap_servers, stop_event):
    while not stop_event.is_set():
        try:
            consume_orders(database, bootstrap_servers, stop_event)
        except Exception:
            logger.warning("Retrying orders consumer")
            stop_event.wait(5)


def consume_orders(database, bootstrap_servers, stop_event: threading.Event):
    from kafka import KafkaConsumer

    servers = [item.strip() for item in bootstrap_servers.split(",") if item.strip()]
    consumer = KafkaConsumer(
        "orders",
        bootstrap_servers=servers,
        group_id="payments",
        enable_auto_commit=False,
        auto_offset_reset="earliest",
        value_deserializer=lambda value: json.loads(value.decode("utf-8")),
    )
    try:
        while not stop_event.is_set():
            records = consumer.poll(timeout_ms=500)
            for messages in records.values():
                for record in messages:
                    event = record.value
                    if isinstance(event, dict) and event.get("type") == "OrderCancelled":
                        order_id = event.get("orderId")
                        if isinstance(order_id, str) and order_id:
                            with transaction(database) as db:
                                cancel_payment(db, order_id)
            if records:
                consumer.commit()
    except Exception:
        if not stop_event.is_set():
            logger.exception("OrderCancelled consumer stopped unexpectedly.")
        raise
    finally:
        consumer.close()
