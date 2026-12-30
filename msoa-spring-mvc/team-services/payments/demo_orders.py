"""Double Orders pour démontrer Payments seul. Ne remplace pas le travail Orders."""

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

app = FastAPI(title="Orders — DOUBLE DE TEST UNIQUEMENT")
orders = {
    "order-123": {"id": "order-123", "userId": "user-1", "total": 249.9,
                  "status": "PENDING_PAYMENT",
                  "customer": {"name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca"},
                  "items": [],
                  "createdAt": "2026-11-12T00:00:00Z"},
    "order-cancelled": {"id": "order-cancelled", "total": 100, "status": "CANCELLED"},
}


orders["order-declined"] = {**orders["order-123"], "id": "order-declined"}


@app.post("/api/orders/{order_id}/payment-failed")
def payment_failed(order_id: str):
    order = get_order(order_id)
    if order["status"] not in ("PENDING_PAYMENT", "CANCELLED"):
        raise HTTPException(409, "Transition refusée")
    order["status"] = "CANCELLED"
    return order


class StatusUpdate(BaseModel):
    status: str


@app.get("/api/orders/{order_id}")
def get_order(order_id: str):
    if order_id not in orders:
        raise HTTPException(404, "Commande inconnue")
    return orders[order_id]


@app.patch("/api/orders/{order_id}/status")
def update_order(order_id: str, body: StatusUpdate):
    order = get_order(order_id)
    if body.status != "PAID" or order["status"] != "PENDING_PAYMENT":
        raise HTTPException(409, "Transition refusée")
    order["status"] = body.status
    return order
