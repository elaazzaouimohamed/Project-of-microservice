from datetime import datetime, timezone
from collections import Counter
from contextlib import asynccontextmanager
from threading import Event, Thread
from uuid import uuid4

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from psycopg import OperationalError
from psycopg.types.json import Jsonb
from starlette.exceptions import HTTPException as StarletteHTTPException
from pydantic import BaseModel, Field

from database import get_connection
from kafka_producer import relay
from security import require_read, require_write


def stock_event(event_type, product, quantity):
    return Jsonb({"type": event_type, "eventId": str(uuid4()), "productId": product,
                  "quantity": quantity, "occurredAt": datetime.now(timezone.utc).isoformat()})


@asynccontextmanager
async def lifespan(app):
    with get_connection() as db:
        db.execute("""
            CREATE TABLE IF NOT EXISTS stock_operation (
                key text PRIMARY KEY, action text NOT NULL, quantities jsonb NOT NULL
            );
            CREATE TABLE IF NOT EXISTS stock_outbox (
                id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, payload jsonb NOT NULL
            );
        """)
        for row in db.execute("SELECT product_id, quantity FROM stock ORDER BY product_id"):
            db.execute("INSERT INTO stock_outbox (payload) VALUES (%s)", (
                stock_event("StockSnapshot", row["product_id"], row["quantity"]),
            ))
    stop = Event()
    worker = Thread(target=relay, args=(stop,), daemon=True)
    worker.start()
    try:
        yield
    finally:
        stop.set()
        worker.join(timeout=4)


app = FastAPI(lifespan=lifespan)


@app.exception_handler(StarletteHTTPException)
async def http_error(_request: Request, error: StarletteHTTPException):
    return JSONResponse(status_code=error.status_code,
                        content={"message": error.detail, "status": error.status_code})


@app.exception_handler(RequestValidationError)
async def validation_error(_request: Request, _error: RequestValidationError):
    return JSONResponse(status_code=400, content={"message": "Invalid inventory items.", "status": 400})


@app.exception_handler(OperationalError)
async def database_unavailable(_request: Request, _error: OperationalError):
    return JSONResponse(status_code=503, content={"message": "Inventory database is unavailable.", "status": 503})


class Item(BaseModel):
    productId: int = Field(strict=True, gt=0, le=2147483647)
    quantity: int = Field(strict=True, gt=0, le=2147483647)


class RequestItems(BaseModel):
    items: list[Item] = Field(min_length=1)


def quantities(request):
    counts = Counter()
    for item in request.items:
        counts[item.productId] += item.quantity
        if counts[item.productId] > 2147483647:
            raise HTTPException(400, "Item quantity is too large.")
    return counts


@app.get("/")
def home():
    return {"status": "UP"}


@app.get("/api/inventory/{product_id}", dependencies=[Depends(require_read)])
def stock(product_id: int):
    with get_connection() as db:
        row = db.execute("SELECT quantity FROM stock WHERE product_id = %s", (product_id,)).fetchone()
    if row is None:
        raise HTTPException(404, f"Unknown product: {product_id}")
    return {"productId": product_id, "stock": row["quantity"]}


@app.post("/api/inventory/check", dependencies=[Depends(require_read)])
def check(request: RequestItems):
    counts = quantities(request)
    with get_connection() as db:
        rows = db.execute("SELECT product_id,quantity FROM stock WHERE product_id=ANY(%s)", (list(counts),))
        found = {row["product_id"]: row["quantity"] for row in rows}
    return {"available": all(found.get(key, 0) >= count for key, count in counts.items())}


def change(request, action, key):
    counts = quantities(request)
    normalized = {str(k): v for k, v in counts.items()}
    with get_connection() as db, db.transaction():
        if key:
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended(%s,0))", (key,))
            previous = db.execute("SELECT action, quantities FROM stock_operation WHERE key=%s", (key,)).fetchone()
            if previous:
                if previous["action"] != action or previous["quantities"] != normalized:
                    raise HTTPException(409, "Idempotency key already used.")
                return {"success": True}
        rows = db.execute("""SELECT product_id, quantity FROM stock WHERE product_id=ANY(%s)
                             ORDER BY product_id FOR UPDATE""", (list(counts),))
        found = {row["product_id"]: row["quantity"] for row in rows}
        for product, count in sorted(counts.items()):
            if product not in found:
                raise HTTPException(404, f"Unknown product: {product}")
            total = found[product] + (count if action == "release" else -count)
            if total < 0:
                raise HTTPException(409, "Insufficient stock.")
            if total > 2147483647:
                raise HTTPException(409, "Stock quantity is too large.")
            db.execute("UPDATE stock SET quantity=%s, updated_at=now()::text WHERE product_id=%s", (total, product))
            db.execute("INSERT INTO stock_outbox (payload) VALUES (%s)", (
                stock_event("StockReserved" if action == "reserve" else "StockReleased", product, total),
            ))
        if key:
            db.execute("INSERT INTO stock_operation VALUES (%s,%s,%s)", (key, action, Jsonb(normalized)))
    return {"success": True}


@app.post("/api/inventory/reserve", dependencies=[Depends(require_write)])
def reserve(request: RequestItems, key: str | None = Header(default=None, alias="Idempotency-Key", max_length=128)):
    return change(request, "reserve", key)


@app.post("/api/inventory/release", dependencies=[Depends(require_write)])
def release(request: RequestItems, key: str | None = Header(default=None, alias="Idempotency-Key", max_length=128)):
    return change(request, "release", key)
