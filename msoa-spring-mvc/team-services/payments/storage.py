"""Local SQLite and shared PostgreSQL transactions."""
import sqlite3
from contextlib import contextmanager
from pathlib import Path

import psycopg
from psycopg.rows import dict_row


class Postgres:
    def __init__(self, connection):
        self.connection = connection

    def execute(self, sql, params=()):
        return self.connection.execute(sql.replace("?", "%s"), params)


@contextmanager
def transaction(database):
    if isinstance(database, str) and database.startswith(("postgresql://", "postgres://")):
        with psycopg.connect(database, row_factory=dict_row, connect_timeout=5) as conn:
            yield Postgres(conn)
    else:
        db = sqlite3.connect(database, timeout=20)
        db.row_factory = sqlite3.Row
        try:
            with db:
                db.execute("BEGIN IMMEDIATE")
                yield db
        finally:
            db.close()


def initialize(database):
    from messaging import ensure_outbox_tables
    if isinstance(database, Path):
        database.parent.mkdir(parents=True, exist_ok=True)
    with transaction(database) as db:
        if isinstance(db, Postgres):
            db.execute("SELECT pg_advisory_xact_lock(8085)")
        db.execute("""CREATE TABLE IF NOT EXISTS payments (
            id TEXT PRIMARY KEY,
            order_id TEXT NOT NULL UNIQUE,
            amount NUMERIC(14,2) NOT NULL CHECK(amount >= 0),
            method TEXT NOT NULL CHECK(method IN ('CARD', 'CASH')),
            status TEXT NOT NULL CHECK(status IN ('SUCCESS', 'FAILED', 'PENDING', 'REFUNDED')),
            created_at TEXT NOT NULL
        )""")
        db.execute("SELECT id, order_id, amount, method, status, created_at FROM payments LIMIT 0")
        ensure_outbox_tables(db)
        db.execute("""CREATE TABLE IF NOT EXISTS declined_orders (
            order_id TEXT PRIMARY KEY, created_at TEXT NOT NULL
        )""")
        db.execute("""CREATE TABLE IF NOT EXISTS cancellations (
            order_id TEXT PRIMARY KEY, received_at TEXT NOT NULL
        )""")
