import sqlite3
import psycopg
from pathlib import Path

sqlite_path = (
    Path(__file__).parent.parent
    / "msoa_sqlite_databases"
    / "inventory"
    / "inventory.db"
)

source = sqlite3.connect(sqlite_path)

columns = [
    row[1]
    for row in source.execute("PRAGMA table_info(stock)")
]

if set(columns) != {"product_id", "quantity", "updated_at"}:
    source.close()
    raise ValueError(f"Structure inattendue : {columns}")

rows = source.execute(
    "SELECT product_id, quantity, updated_at FROM stock"
).fetchall()

source.close()

with psycopg.connect(
    host="localhost",
    port=5433,
    dbname="inventory_db",
    user="inventory_user",
    password="inventory_dev_password"
) as destination:

    destination.execute("""
        CREATE TABLE IF NOT EXISTS stock (
            product_id INTEGER PRIMARY KEY,
            quantity INTEGER NOT NULL CHECK (quantity >= 0),
            updated_at TEXT
        )
    """)

    for row in rows:
        destination.execute("""
            INSERT INTO stock
                (product_id, quantity, updated_at)
            VALUES (%s, %s, %s)
            ON CONFLICT (product_id) DO NOTHING
        """, row)

    total = destination.execute(
        "SELECT COUNT(*) FROM stock"
    ).fetchone()[0]

print("Migration terminee")
print("Produits SQLite :", len(rows))
print("Produits PostgreSQL :", total)