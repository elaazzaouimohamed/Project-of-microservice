"""Import a SQLite snapshot into an empty Orders PostgreSQL database."""
import csv
import io
from pathlib import Path
import sqlite3
import subprocess
import sys

source = Path(sys.argv[1]).resolve(strict=True)
db = sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)
db.execute("BEGIN")
sql = io.StringIO()
sql.write("BEGIN; LOCK TABLE orders, order_items IN EXCLUSIVE MODE;\n")
sql.write("""DO $$ BEGIN
    IF EXISTS (SELECT FROM orders) OR EXISTS (SELECT FROM order_items) THEN
        RAISE EXCEPTION 'Target database must be empty';
    END IF;
END $$;
""")
for table, columns in [
    ("orders", "id,user_id,customer_name,customer_address,customer_city,total,status,created_at"),
    ("order_items", "id,order_id,product_id,name,price,quantity"),
]:
    sql.write(f"COPY {table} ({columns}) FROM STDIN WITH CSV;\n")
    writer = csv.writer(sql, quoting=csv.QUOTE_ALL, lineterminator="\n")
    writer.writerows(db.execute(f"SELECT {columns} FROM {table}"))
    sql.write("\\.\n")
sql.write("""SELECT setval(pg_get_serial_sequence('order_items','id'),
    COALESCE(MAX(id), 1), MAX(id) IS NOT NULL) FROM order_items;
COMMIT;
""")
subprocess.run(["docker", "compose", "-f", "compose.lab8.yaml", "exec", "-T",
                "postgres", "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "orders_lab",
                "-d", "orders_db"], input=sql.getvalue().encode(), check=True)
