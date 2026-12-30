"""Offline SQLite -> empty PostgreSQL database. Stop writers before running."""
import os
import sqlite3
import sys
from contextlib import closing
from decimal import Decimal
from pathlib import Path
from storage import initialize, transaction


def migrate(source, target):
    if not target.startswith(("postgres://", "postgresql://")):
        raise ValueError("PostgreSQL target required")
    initialize(target)
    with closing(sqlite3.connect(Path(source).resolve().as_uri() + "?mode=ro", uri=True)) as src, transaction(target) as dest:
        src.execute("BEGIN")
        tables = {r[0] for r in src.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if "payments" not in tables:
            raise ValueError("Missing payments table")
        for table, fields in [
            ("payments", "id,order_id,amount,method,status,created_at"),
            ("rabbit_outbox", "message_id,order_id,payload,created_at,published_at"),
            ("kafka_outbox", "event_id,order_id,payload,created_at,published_at"),
            ("cancellations", "order_id,received_at"),
            ("declined_orders", "order_id,created_at"),
        ]:
            if dest.execute(f"SELECT 1 FROM {table} LIMIT 1").fetchone():
                raise ValueError("Target must be empty")
            if table not in tables:
                continue
            count, amount = 0, Decimal(0)
            values = ",".join("?" for _ in fields.split(","))
            for row in src.execute(f"SELECT {fields} FROM {table} ORDER BY rowid"):
                dest.execute(f"INSERT INTO {table} ({fields}) VALUES ({values})", row)
                count += 1
                if table == "payments":
                    amount += Decimal(str(row[2]))
            if dest.execute(f"SELECT count(*) AS n FROM {table}").fetchone()["n"] != count:
                raise ValueError("Count mismatch")
            if table == "payments" and dest.execute("SELECT coalesce(sum(amount),0) AS n FROM payments").fetchone()["n"] != amount:
                raise ValueError("Amount mismatch")
            print(table, count)


if __name__ == "__main__":
    migrate(sys.argv[1], os.environ["DATABASE_URL"])
