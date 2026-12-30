"""Payments — contrat API v16 du groupe, port 8085."""

import asyncio
import json
import os
import sqlite3
import threading
from contextlib import asynccontextmanager
import psycopg
from storage import transaction, initialize, Postgres
from security import Access, orders_tls
from service_token import ServiceToken
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from pathlib import Path
from typing import Literal
from urllib.parse import quote
from uuid import uuid4

import httpx
from messaging import ensure_outbox_tables, outbox_relay_loop, order_cancelled_consumer
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from starlette.exceptions import HTTPException as StarletteHTTPException

SELECT = 'SELECT id, order_id AS "orderId", amount, method, status, created_at AS "createdAt" FROM payments'


class PaymentCreate(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)
    orderId: str = Field(min_length=1, max_length=100)
    method: Literal["CARD", "CASH"]


class Payment(BaseModel):
    id: str
    orderId: str
    amount: float
    method: Literal["CARD", "CASH"]
    status: Literal["SUCCESS", "FAILED", "PENDING", "REFUNDED"]
    createdAt: str


class Declined(HTTPException):
    """Definitive refusal by the simulator, distinct from a network failure."""


def create_app(db_path=None, orders_url=None, orders_transport=None, auth_url=None,
               rabbitmq_url=None, kafka_bootstrap_servers=None, enable_refund_consumer=None):
    database = Path(db_path or os.getenv("PAYMENT_DB", Path(__file__).parent / "data" / "payments.db"))
    if db_path is None and os.getenv("DATABASE_URL"):
        database = os.environ["DATABASE_URL"]
    access = Access()
    service_token = ServiceToken()
    orders_url = (orders_url or os.getenv("ORDERS_URL", "http://localhost:8084")).rstrip("/")
    auth_url = (auth_url or os.getenv("AUTH_URL", "")).rstrip("/")
    rabbitmq_url = rabbitmq_url or os.getenv("RABBITMQ_URL", "amqp://guest:guest@localhost:5672/")
    kafka_bootstrap_servers = kafka_bootstrap_servers or os.getenv("KAFKA_BOOTSTRAP_SERVERS", "localhost:9092")
    if enable_refund_consumer is None:
        enable_refund_consumer = os.getenv("KAFKA_CONSUME_ORDER_CANCELLED", "false").lower() in {"1", "true", "yes"}

    def connect():
        return transaction(database)

    async def register(url):
        entry = {"name": os.getenv("REGISTRY_NAME", "payments"),
                 "address": os.getenv("PAYMENTS_ADDRESS", "http://payments:8085")}
        async with httpx.AsyncClient(timeout=5, trust_env=False) as client:
            while True:
                try:
                    result = await client.post(url.rstrip("/") + "/registry/register", json=entry)
                    result.raise_for_status()
                except httpx.HTTPError:
                    import logging
                    logging.getLogger(__name__).warning("Registration pending, retrying in 10s")
                    await asyncio.sleep(10)
                else:
                    await asyncio.sleep(60)

    @asynccontextmanager
    async def lifespan(app):
        for attempt in range(12):
            try:
                initialize(database)
                break
            except psycopg.OperationalError:
                if attempt == 11:
                    raise
                await asyncio.sleep(2)
        with httpx.Client(trust_env=False, timeout=5, verify=orders_tls(orders_url), transport=orders_transport, follow_redirects=False) as client:
            app.state.http = client
            stop_consumer = threading.Event()
            app.state.stop_consumer = stop_consumer
            app.state.outbox_task = None if orders_transport is not None else asyncio.create_task(
                outbox_relay_loop(database, rabbitmq_url, kafka_bootstrap_servers, notify_declines)
            )
            app.state.refund_consumer_thread = None
            if enable_refund_consumer:
                worker = threading.Thread(target=order_cancelled_consumer,
                    args=(database, kafka_bootstrap_servers, stop_consumer),
                    name="payments-order-cancelled-consumer", daemon=True)
                worker.start()
                app.state.refund_consumer_thread = worker
            registry = os.getenv("REGISTRY_URL")
            registration = asyncio.create_task(register(registry)) if registry else None
            yield
            if registration:
                registration.cancel()
                await asyncio.gather(registration, return_exceptions=True)
            stop_consumer.set()
            worker = app.state.refund_consumer_thread
            if worker is not None:
                await asyncio.to_thread(worker.join, 5)
            if app.state.outbox_task:
                app.state.outbox_task.cancel()
                await asyncio.gather(app.state.outbox_task, return_exceptions=True)

    app = FastAPI(title="MSOA Payments — Contrat v16", version="16.0.1", lifespan=lifespan)
    app.add_middleware(
        CORSMiddleware,
        allow_origins=[value.strip() for value in os.getenv(
            "CORS_ORIGINS", "http://localhost:5173,http://127.0.0.1:5173"
        ).split(",") if value.strip()],
        allow_methods=["GET", "POST"], allow_headers=["Content-Type", "Authorization"],
    )

    @app.exception_handler(StarletteHTTPException)
    async def http_error(request, exc):
        return JSONResponse(status_code=exc.status_code,
                            content={"message": str(exc.detail), "status": exc.status_code}, headers=exc.headers)

    @app.exception_handler(RequestValidationError)
    async def validation_error(request, exc):
        return JSONResponse(status_code=400, content={
            "message": "orderId is required and method must be CARD or CASH.", "status": 400})

    @app.exception_handler(psycopg.OperationalError)
    @app.exception_handler(sqlite3.OperationalError)
    async def storage_error(request, exc):
        return JSONResponse(status_code=503, content={"message": "Payment storage is unavailable.", "status": 503})

    @app.exception_handler(Exception)
    async def unexpected_error(request, exc):
        return JSONResponse(status_code=500, content={"message": "Internal server error.", "status": 500})

    def remote(method, url, authorization, service, **kwargs):
        if service == "Orders" and method != "GET":
            try:
                technical = service_token.authorization()
                if technical:
                    authorization = technical
                elif os.getenv("ORDERS_TOKEN_FILE"):
                    authorization = "Bearer " + Path(os.environ["ORDERS_TOKEN_FILE"]).read_text().strip()
            except (httpx.HTTPError, OSError, ValueError, KeyError) as error:
                raise HTTPException(503, "Payments service authentication is unavailable.") from error
        headers = {"Authorization": authorization} if authorization else {}
        try:
            response = app.state.http.request(method, url, headers=headers, **kwargs)
        except httpx.RequestError:
            raise HTTPException(503, f"{service} service is unavailable.") from None
        if response.status_code in (401, 403):
            raise HTTPException(response.status_code, "Invalid token or access denied.")
        if response.status_code == 404 and method == "GET" and service == "Orders":
            raise HTTPException(404, "Order not found.")
        if not response.is_success:
            raise HTTPException(502, f"{service} service returned an unexpected error.")
        try:
            data = response.json()
        except ValueError:
            raise HTTPException(502, f"{service} service returned invalid JSON.") from None
        if not isinstance(data, dict):
            raise HTTPException(502, f"{service} service returned an invalid response.")
        return data

    def notify_declines():
        # Orders accepts a repeated cancellation. Do not persist customer tokens.
        with connect() as db:
            pending = db.execute("SELECT order_id FROM declined_orders ORDER BY created_at LIMIT 10").fetchall()
        for item in pending:
            oid = item["order_id"]
            url = orders_url + "/api/orders/" + quote(oid, safe="") + "/payment-failed"
            try:
                result = remote("POST", url, None, "Orders")
            except (HTTPException, OSError):
                continue
            if result.get("id") == oid and result.get("status") == "CANCELLED":
                with connect() as db:
                    db.execute("DELETE FROM declined_orders WHERE order_id = ?", (oid,))

    def authenticate(request: Request):
        if access.keys:
            scope = "payments.read" if request.method == "GET" else "payments.write"
            request.state.claims = access.check(request.headers.get("authorization", ""), scope)
        if not auth_url:
            return
        authorization = request.headers.get("authorization", "")
        parts = authorization.split()
        if len(parts) != 2 or parts[0].lower() != "bearer":
            raise HTTPException(401, "Invalid or missing token.")
        user = remote("GET", auth_url + "/api/auth/me", authorization, "Auth")
        if not isinstance(user.get("id"), str) or not user["id"]:
            raise HTTPException(502, "Auth service returned an invalid user.")

    def get_order(url, order_id, authorization):
        order = remote("GET", url, authorization, "Orders")
        if order.get("id") != order_id or not isinstance(order.get("status"), str):
            raise HTTPException(502, "Orders service returned an invalid order.")
        return order

    def total(order):
        try:
            amount = Decimal(str(order["total"]))
            if not amount.is_finite() or amount < 0 or amount > Decimal("999999999999.99"):
                raise ValueError
            return float(amount.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))
        except (KeyError, InvalidOperation, ValueError, TypeError):
            raise HTTPException(502, "Orders service returned an invalid total.") from None

    def shipment_requested(order, order_id):
        customer = order.get("customer")
        if not isinstance(customer, dict) or any(
            not isinstance(customer.get(key), str) or not customer[key].strip()
            for key in ("name", "address", "city")
        ):
            raise HTTPException(502, "Orders service returned an invalid delivery address.")
        return {
            "messageId": str(uuid4()),
            "type": "ShipmentRequested",
            "orderId": order_id,
            "address": f"{customer['address'].strip()}, {customer['city'].strip()}",
            "customer": {key: customer[key].strip() for key in ("name", "address", "city")},
        }

    def payment_event(payment, event_type, reason=None):
        event = {
            "eventId": str(uuid4()),
            "type": event_type,
            "orderId": payment["orderId"],
            "occurredAt": datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
            "paymentId": payment["id"],
        }
        if event_type == "PaymentSucceeded":
            event.update({"amount": float(payment["amount"]), "method": payment["method"]})
        else:
            event["reason"] = reason or "Payment synchronization failed."
        return event

    @app.get("/live")
    def live():
        return {"status": "ok"}

    @app.get("/health")
    def health():
        with connect() as db:
            db.execute("SELECT 1")
        return {"status": "ok", "service": "payments", "ordersUrl": orders_url,
                "authValidation": bool(auth_url or access.keys)}

    @app.get("/api/payments", response_model=list[Payment], dependencies=[Depends(authenticate)])
    def list_payments():
        with connect() as db:
            return [dict(row) for row in db.execute(SELECT + " ORDER BY created_at DESC, id DESC")]

    @app.get("/api/payments/order/{orderId}", response_model=Payment, dependencies=[Depends(authenticate)])
    def payment_by_order(orderId: str):
        with connect() as db:
            row = db.execute(SELECT + " WHERE order_id = ?", (orderId,)).fetchone()
        if row is None:
            raise HTTPException(404, f"Payment not found for order: {orderId}")
        return dict(row)

    @app.post("/api/payments", response_model=Payment, status_code=201, dependencies=[Depends(authenticate)])
    def process_payment(body: PaymentCreate, request: Request):
        authorization = request.headers.get("authorization")
        url = orders_url + "/api/orders/" + quote(body.orderId, safe="")
        # Un seul paiement par commande, y compris en cas d'appels simultanés.
        with connect() as db:
            existing = db.execute(SELECT + " WHERE order_id = ?", (body.orderId,)).fetchone()
            if existing:
                if existing["status"] != "PENDING" or existing["method"] != body.method:
                    raise HTTPException(409, "Payment already attempted for this order.")
                amount = float(existing["amount"])
            else:
                order = get_order(url, body.orderId, authorization)
                if access.keys and order.get("userId") != request.state.claims["sub"] and "payments.manage" not in request.state.claims["scope"].split():
                    raise HTTPException(403, "Not the owner of this order")
                if order["status"] != "PENDING_PAYMENT":
                    raise HTTPException(409, "Order is not awaiting payment.")
                amount = total(order)
                shipment_requested(order, body.orderId)
                inserted = db.execute("INSERT INTO payments VALUES (?, ?, ?, ?, 'PENDING', ?) ON CONFLICT(order_id) DO NOTHING",
                           (str(uuid4()), body.orderId, amount, body.method,
                            datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")))
                if not inserted.rowcount:
                    raise HTTPException(409, "Payment already attempted for this order.")

        try:
            with connect() as db:
                lock = " FOR UPDATE" if isinstance(db, Postgres) else ""
                current = db.execute("SELECT status FROM payments WHERE order_id = ?" + lock,
                                     (body.orderId,)).fetchone()
                if current["status"] != "PENDING":
                    raise HTTPException(409, "Payment already attempted for this order.")
                if db.execute("SELECT 1 FROM cancellations WHERE order_id = ?", (body.orderId,)).fetchone():
                    raise HTTPException(409, "Order cancelled")
                # Relecture pour détecter une modification avant le PATCH.
                order = get_order(url, body.orderId, authorization)
                if access.keys and order.get("userId") != request.state.claims["sub"] and "payments.manage" not in request.state.claims["scope"].split():
                    raise HTTPException(403, "Not the owner of this order")
                if order["status"] not in ("PENDING_PAYMENT", "PAID") or total(order) != amount:
                    raise HTTPException(502, "Order changed before payment confirmation.")
                shipment_message = shipment_requested(order, body.orderId)
                if order["status"] == "PENDING_PAYMENT" and body.orderId == os.getenv("SIMULATE_DECLINE_ORDER_ID"):
                    raise Declined(409, "Payment declined.")
                try:
                    updated = order if order["status"] == "PAID" else remote("PATCH", url + "/status", authorization, "Orders", json={"status": "PAID"})
                except HTTPException as error:
                    if error.status_code != 503:
                        raise
                    updated = get_order(url, body.orderId, authorization)
                    if updated["status"] != "PAID" or total(updated) != amount:
                        raise error
                if updated.get("id") != body.orderId or updated.get("status") != "PAID":
                    raise HTTPException(502, "Orders did not confirm status PAID.")
                db.execute("UPDATE payments SET status = 'SUCCESS' WHERE order_id = ?", (body.orderId,))
                payment = dict(db.execute(SELECT + " WHERE order_id = ?", (body.orderId,)).fetchone())
                db.execute(
                    "INSERT INTO rabbit_outbox(message_id, order_id, payload, created_at) VALUES (?, ?, ?, ?)",
                    (shipment_message["messageId"], body.orderId,
                     json.dumps(shipment_message, ensure_ascii=False), payment["createdAt"]),
                )
                event = payment_event(payment, "PaymentSucceeded")
                db.execute(
                    "INSERT INTO kafka_outbox(event_id, order_id, payload, created_at) VALUES (?, ?, ?, ?)",
                    (event["eventId"], body.orderId, json.dumps(event, ensure_ascii=False), payment["createdAt"]),
                )
                return payment
        except Exception as exc:
            if not isinstance(exc, HTTPException) or exc.status_code in (401, 403, 503):
                # Unknown outcome: never publish failure for a lost confirmation.
                raise
            with connect() as db:
                row = db.execute(SELECT + " WHERE order_id = ?", (body.orderId,)).fetchone()
                if row is not None and db.execute(
                    "UPDATE payments SET status = 'FAILED' WHERE order_id = ? AND status = 'PENDING'",
                    (body.orderId,)
                ).rowcount:
                    payment = dict(row)
                    if isinstance(exc, Declined):
                        db.execute("INSERT INTO declined_orders VALUES (?, ?) ON CONFLICT DO NOTHING",
                                   (body.orderId, payment["createdAt"]))
                    event = payment_event(payment, "PaymentFailed",
                        str(exc.detail) if isinstance(exc, HTTPException) else "Payment synchronization failed.")
                    db.execute(
                        "INSERT INTO kafka_outbox(event_id, order_id, payload, created_at) VALUES (?, ?, ?, ?) "
                        "ON CONFLICT(event_id) DO NOTHING",
                        (event["eventId"], body.orderId, json.dumps(event, ensure_ascii=False), payment["createdAt"]),
                    )
            if isinstance(exc, Declined):
                notify_declines()
            raise

    @app.post("/api/payments/order/{orderId}/refund", response_model=Payment)
    def refund(orderId: str, request: Request):
        from messaging import cancel_payment
        if not access.keys:
            raise HTTPException(403, "Refunds require JWT")
        access.check(request.headers.get("authorization", ""), "payments.refund")
        with connect() as db:
            row = db.execute(SELECT + " WHERE order_id = ?", (orderId,)).fetchone()
            if not row:
                raise HTTPException(404, "Payment not found")
            if row["status"] not in ("SUCCESS", "REFUNDED"):
                raise HTTPException(409, "Payment cannot be refunded")
            cancel_payment(db, orderId)
            return dict(db.execute(SELECT + " WHERE order_id = ?", (orderId,)).fetchone())

    return app


app = create_app()
