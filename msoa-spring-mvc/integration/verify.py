"""Exercise the corrected system with real HTTP, RabbitMQ, Kafka and inventory state."""
import datetime as dt
import os
from decimal import Decimal
from pathlib import Path
import time
from concurrent.futures import ThreadPoolExecutor

from probe import call, claim, endpoint, outcome, token

def require(name, result, expected):
    data = outcome(name, result, False)
    if result[0] != expected:
        raise AssertionError(f"{name}: expected HTTP {expected}, received {result}")
    return data

def until(name, action, predicate, timeout=55):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = action()
        if predicate(value):
            outcome(name, value, False)
            return value[1]
        time.sleep(1)
    raise AssertionError(f"{name}: last response {value}")

def api(path, method="GET", body=None, bearer=None):
    return call(8080, path, method, body, bearer)

def technical(name):
    secret = os.getenv("MSOA_TEST_ORDERS_SECRET")
    if not secret:
        secret = Path(f"/var/lib/msoa/{name}-client-secret").read_text().strip()
    status, body = call(8181,"/realms/msoa/protocol/openid-connect/token","POST",form={
        "grant_type":"client_credentials","client_id":f"msoa-{name}-internal",
        "client_secret":secret
    })
    if status != 200:
        raise AssertionError(f"{name} client credentials HTTP {status}: {body}")
    return body["access_token"]

def check():
    for port, path in ((8181,"/realms/msoa/.well-known/openid-configuration"),
                       (8080,"/actuator/health"),(8081,"/actuator/health"),(8082,"/products"),
                       (8083,"/"),(8084,"/actuator/health"),(8085,"/health"),
                       (8086,"/health/ready"),(8087,"/health/live" if os.getenv("MSOA_TEST_ENDPOINTS") else "/health/ready")):
        until(f"Service ready at {port}",lambda:call(port,path),lambda r:r[0] == 200,120)
    customer = token("msoa-lab")
    shipping = token("msoa-shipping")
    assert customer and shipping
    require("Frontend HTML",call(5173,"/"),200)
    profile=require("Auth Keycloak via frontend reverse proxy",call(5173,"/backend/api/auth/me",token=customer),200)
    assert profile["id"] == claim(customer,"sub")
    require("Orders requires bearer",api("/api/orders?userId=guest"),401)
    baseline = require("Dashboard before integration test",api("/api/dashboard",bearer=customer),200)
    product=require("Catalog via gateway",api("/products/1",bearer=customer),200)
    start=require("Inventory via gateway",api("/api/inventory/1",bearer=customer),200)
    assert start["productId"] == 1

    def create(quantity=1, expected=201):
        return require("Create order",api("/api/orders","POST",{
            "userId":profile["id"], "customer":{"name":"Client test","address":"Rue de laboratoire","city":"Rabat"},
            "items":[{"productId":1,"quantity":quantity}]},customer),expected)

    def pay(order):
        data=require("Pay order with renewed technical callback",api("/api/payments","POST",
                     {"orderId":order["id"],"method":"CARD"},customer),201)
        assert data["status"] == "SUCCESS" and data["amount"] == order["total"]
        return data

    order=create()
    assert order["status"]=="PENDING_PAYMENT" and order["total"]==product["price"]
    after=require("Stock after reservation",api("/api/inventory/1",bearer=customer),200)
    assert after["stock"]==start["stock"]-1
    create(start["stock"]+10,409)
    payment=pay(order)
    ship_path=f"/api/shipments/order/{order['id']}"
    shipment=until("Shipment created by RabbitMQ",lambda:api(ship_path,bearer=shipping),
                   lambda response:response[0]==200 and response[1].get("status")=="PREPARING")
    require("Shipping changes status",api(f"/api/shipments/{shipment['id']}/status","PATCH",
             {"status":"SHIPPED"},shipping),200)
    current=require("Order after Shipping callback",api(f"/api/orders/{order['id']}",bearer=customer),200)
    assert current["status"]=="SHIPPED"
    require("Shipped order cannot be cancelled",api(f"/api/orders/{order['id']}/cancel","POST",bearer=customer),409)

    pending=create()
    result=require("Cancel pending order",api(f"/api/orders/{pending['id']}/cancel","POST",bearer=customer),200)
    assert result["status"]=="CANCELLED"
    refundable=create()
    refund_payment=pay(refundable)
    cancelled=require("Cancel paid order before shipment leaves",api(f"/api/orders/{refundable['id']}/cancel",
                      "POST",bearer=customer),200)
    assert cancelled["status"]=="CANCELLED"
    until("Payment refunded from OrderCancelled",lambda:api(f"/api/payments/order/{refundable['id']}",bearer=customer),
          lambda result:result[0]==200 and result[1].get("status")=="REFUNDED")
    ending=require("Stock after both cancellation paths",api("/api/inventory/1",bearer=customer),200)
    assert ending["stock"]==start["stock"]-1

    orders_tech=technical("orders")
    key = "verify-"+dt.datetime.now(dt.timezone.utc).isoformat()
    from urllib.request import Request, urlopen
    from urllib.error import HTTPError
    import json
    def reserve(quantity, operation=key, product=1):
        body=json.dumps({"items":[{"productId":product,"quantity":quantity}]}).encode()
        request=Request(endpoint(8083)+"/api/inventory/reserve",body,{"Content-Type":"application/json",
              "Authorization":"Bearer "+orders_tech,"Idempotency-Key":operation})
        try:
            with urlopen(request,timeout=5) as result:
                return result.status
        except HTTPError as result:
            return result.code
    assert reserve(1)==200
    assert reserve(1)==200
    assert reserve(2)==409
    stock=require("Stock after duplicated reserve",api("/api/inventory/1",bearer=customer),200)
    assert stock["stock"]==ending["stock"]-1
    require("Restore idempotency test unit",api("/api/inventory/release","POST",{"items":[{"productId":1,"quantity":1}]},orders_tech),200)
    product_two=require("Stock before concurrent reservations",api("/api/inventory/2",bearer=customer),200)
    initial=product_two["stock"]
    assert initial>=2
    assert reserve(initial-1,key+"-setup",2)==200
    with ThreadPoolExecutor(max_workers=2) as pool:
        competing=list(pool.map(lambda suffix: reserve(1,key+suffix,2),("-first","-second")))
    assert sorted(competing)==[200,409], competing
    require("Restore stock after concurrency test",api("/api/inventory/release","POST",
        {"items":[{"productId":2,"quantity":initial}]},orders_tech),200)
    print("PASS: simultaneous reservations cannot oversell the last unit.",flush=True)
    retained = Decimal(str(baseline["netRevenue"])) + Decimal(str(payment["amount"]))
    dashboard=until("Dashboard reflects retained revenue",lambda:api("/api/dashboard",bearer=customer),
          lambda result:result[0]==200 and result[1].get("orders",0)>=baseline["orders"]+3
          and result[1].get("successfulPayments",0)>=baseline["successfulPayments"]+2
          and Decimal(str(result[1].get("netRevenue"))) == retained
          and result[1].get("pendingShipments") == baseline["pendingShipments"])
    assert dashboard["currency"]=="MAD" and dashboard["customers"]>=1
    print("PASS: checkout, negative stock test, shipping, cancellations, refund, idempotency and dashboard.",
          flush=True)

if __name__=="__main__":
    check()
