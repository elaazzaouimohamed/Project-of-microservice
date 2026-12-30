"""Integration probes for the MSOA disposable lab. Never prints access tokens."""
import base64
import datetime as dt
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

def endpoint(port):
    endpoints = json.loads(os.getenv("MSOA_TEST_ENDPOINTS", "{}"))
    return endpoints.get(str(port), f"http://127.0.0.1:{port}")

def call(port, path, method="GET", body=None, token=None, form=None):
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if form:
        body = urllib.parse.urlencode(form).encode()
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    elif body is not None:
        body = json.dumps(body).encode()
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(f"{endpoint(port)}{path}", body, headers, method=method)
    try:
        response = urllib.request.urlopen(request, timeout=28)
    except urllib.error.HTTPError as failure:
        response = failure
    except (TimeoutError, urllib.error.URLError) as failure:
        return 0, {"network": str(failure)}
    with response:
        raw = response.read()
        try:
            return response.status, json.loads(raw)
        except (ValueError, UnicodeError):
            return response.status, {"bytes": len(raw)}

def outcome(name, result, include=False):
    status, data = result
    record = {"test": name, "status": status}
    if include or status >= 400 or not status:
        record["body"] = data
    print(json.dumps(record, ensure_ascii=False), flush=True)
    return data

def token(username):
    code, reply = call(8181, "/realms/msoa/protocol/openid-connect/token", "POST", form={
        "client_id": "msoa-lab", "grant_type": "password", "username": username,
        "password": "msoa-local-test-only",
    })
    print(json.dumps({"test": "Keycloak token " + username, "status": code,
                      **({"error": reply.get("error_description", reply.get("error", reply.get("network")))} if code != 200 else {})}), flush=True)
    return reply.get("access_token")

def claim(token_value, key):
    encoded = token_value.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))[key]

def fixture_order(user_id, status="PENDING_PAYMENT"):
    key = str(uuid.uuid4())
    subprocess.run(["psql","-h","127.0.0.1","-U","orders","-d","orders_db",
                    "-v","ON_ERROR_STOP=1","-v",f"id={key}","-v",f"user={user_id}","-v",f"status={status}"],
                   input="""INSERT INTO orders VALUES (:'id', :'user', 'Client test', 'Rue test', 'Rabat', 25.00, :'status', now());
INSERT INTO order_items VALUES (:'id', 0, 1, 'Produit test', 25.00, 1);""",
                   text=True, check=True, stdout=subprocess.DEVNULL)
    return key

def publish_order_fixture(user, order_id):
    message = {"eventId":str(uuid.uuid4()),"type":"OrderCreated","orderId":order_id,
               "occurredAt":dt.datetime.now(dt.timezone.utc).isoformat(),"userId":user,"total":25}
    subprocess.run(["/opt/kafka/bin/kafka-console-producer.sh","--bootstrap-server","127.0.0.1:29092","--topic","orders"],
                   input=json.dumps(message)+"\n", text=True, check=True, timeout=20)

def inventory_probes(customer, auth_token):
    outcome("Inventory REST with Keycloak token", call(8083, "/api/inventory/1", token=customer))
    if auth_token:
        outcome("Inventory REST with Auth token", call(8083, "/api/inventory/1", token=auth_token))
    sys.path.insert(0,"/opt/python/inventory")
    sys.path.insert(0,"/srv/inventory/inventory-backend")
    import grpc
    import inventory_pb2 as proto
    import inventory_pb2_grpc as stub
    import jwt
    signed = jwt.encode({"iss":"msoa-auth","aud":"inventory-service","sub":"lab-inventory",
                         "scope":"inventory:read inventory:write","exp":int(time.time())+600},
                        Path("/run/msoa/inventory-secret").read_text(),algorithm="HS256")
    outcome("Inventory REST with required JWT", call(8083, "/api/inventory/1", token=signed), True)
    lines = {"items":[{"productId":1,"quantity":1}]}
    reserve = call(8083,"/api/inventory/reserve","POST",lines,signed)
    outcome("Inventory reserve with required JWT", reserve, True)
    outcome("Inventory reserve insufficient", call(8083,"/api/inventory/reserve","POST",
            {"items":[{"productId":1,"quantity":100000}]},signed),True)
    if reserve[0] == 200:
        outcome("Inventory release with required JWT", call(8083,"/api/inventory/release","POST",lines,signed), True)
    certs = Path("/srv/inventory/inventory-backend/certs")
    creds = grpc.ssl_channel_credentials((certs/"ca.crt").read_bytes(), (certs/"client.key").read_bytes(),
                                         (certs/"client.crt").read_bytes())
    with grpc.secure_channel("localhost:50051", creds) as channel:
        try:
            response = stub.InventoryServiceStub(channel).CheckAvailability(
                proto.CheckRequest(items=[proto.InventoryItem(productId=1,quantity=1)]),timeout=5)
            print(json.dumps({"test":"Inventory gRPC native schema mTLS","available":response.available}),flush=True)
            wrong = channel.unary_unary("/inventory.InventoryService/CheckAvailability")
            wrong(b"\x0a\x01\x31\x10\x01",timeout=5)
            print(json.dumps({"test":"Inventory gRPC Orders wire schema","grpc":"OK"}),flush=True)
        except grpc.RpcError as failure:
            print(json.dumps({"test":"Inventory gRPC call","grpc":failure.code().name,
                              "detail":failure.details()}),flush=True)

def main():
    for port, path in ((8080, "/actuator/health"), (8081, "/api/auth/me"),
                       (8181, "/realms/msoa/.well-known/openid-configuration")):
        for _ in range(70):
            if call(port, path)[0] in (200, 401):
                break
            time.sleep(1)
    for name, port, path in [
        ("Frontend HTML",5173,"/"),("Auth routing",8081,"/api/auth/me"),("Catalog HTTP",8082,"/products"),
        ("Inventory HTTP",8083,"/"),("Orders health",8084,"/actuator/health"),("Payments health",8085,"/health"),
        ("Shipping health",8086,"/health/ready"),("Analytics health",8087,"/health/ready"),
        ("Gateway health",8080,"/actuator/health"),("Gateway orders without token",8080,"/api/orders?userId=lab")]:
        outcome(name,call(port,path))
    email=f"integration-{uuid.uuid4().hex[:8]}@example.test"
    password="local-test-password"
    outcome("Auth register through Gateway",call(8080,"/api/auth/register","POST",
            {"name":"Test Integration","email":email,"password":password}))
    login=outcome("Auth login through Gateway",call(8080,"/api/auth/login","POST",{"email":email,"password":password}))
    legacy=login.get("token")
    if legacy:
        print(json.dumps({"test":"Auth issued token algorithm","issuer":claim(legacy,"iss"),
                          "jws":json.loads(base64.urlsafe_b64decode(legacy.split(".")[0]+"=="))["alg"]}),flush=True)
        outcome("Auth me with Auth token direct",call(8081,"/api/auth/me",token=legacy))
        outcome("Auth me with Auth token via Gateway",call(8080,"/api/auth/me",token=legacy))
    customer=token("msoa-lab")
    shipping=token("msoa-shipping")
    payments=token("msoa-payments")
    if not customer:
        return
    user=claim(customer,"sub")
    outcome("Auth me with Keycloak token",call(8081,"/api/auth/me",token=customer))
    outcome("Catalog original list",call(8082,"/products"),True)
    subprocess.run(["node","-e","""
const {MongoClient}=require('mongodb');
(async () => {
  const c = new MongoClient('mongodb://127.0.0.1:27017');
  try { await c.db('catalog_db').collection('products').updateOne({id:1}, {
    $setOnInsert:{id:1,name:'Integration test product',price:25,category:'Test',image:'',description:'Fixture'}
  },{upsert:true}); } finally { await c.close(); }
})().catch(e=>{console.error(e.message); process.exit(1);});"""],
        cwd="/srv/catalog",check=True)
    outcome("Catalog product via Gateway",call(8080,"/products/1",token=customer),True)
    inventory_probes(customer,legacy)
    order={"userId":user,"customer":{"name":"Client test","address":"Rue test","city":"Rabat"},
           "items":[{"productId":1,"quantity":1}]}
    outcome("Create order via Gateway",call(8080,"/api/orders","POST",order,customer),True)
    outcome("Analytics via Gateway",call(8080,"/api/analytics/summary",token=customer),True)
    outcome("Dashboard via Gateway",call(8080,"/api/dashboard",token=customer))
    fixture=fixture_order(user)
    outcome("Orders fixture read via Gateway",call(8080,f"/api/orders/{fixture}",token=customer))
    publish_order_fixture(user,fixture)
    for _ in range(15):
        reply=call(8087,f"/api/analytics/events?orderId={fixture}")
        if reply[0]==200 and "OrderCreated" in json.dumps(reply[1]):
            break
        time.sleep(1)
    outcome("Analytics consumed Kafka OrderCreated fixture",reply,True)
    outcome("Payments read via Gateway",call(8080,"/api/payments",token=customer))
    outcome("Payments to Orders using customer's JWT",call(8080,"/api/payments","POST",
            {"orderId":fixture,"method":"CARD"},customer),True)
    outcome("Order state after payment",call(8084,f"/api/orders/{fixture}",token=customer),True)
    if payments:
        outcome("Orders PATCH with Payments identity",call(8084,f"/api/orders/{fixture}/status","PATCH",
                {"status":"PAID"},payments),True)
    ship_id=fixture_order(user,status="PAID")
    sys.path.insert(0,"/opt/python/payments")
    import pika
    conn=pika.BlockingConnection(pika.URLParameters("amqp://guest:guest@127.0.0.1:5672/"))
    try:
        ch=conn.channel()
        ch.queue_declare("shipping_requests",durable=True)
        msg={"messageId":str(uuid.uuid4()),"type":"ShipmentRequested","orderId":ship_id,
             "address":"Rue test, Rabat","customer":order["customer"]}
        for _ in range(2):
            ch.basic_publish(exchange="",routing_key="shipping_requests",body=json.dumps(msg),
                             properties=pika.BasicProperties(delivery_mode=2))
    finally:
        conn.close()
    for _ in range(14):
        response=call(8086,f"/api/shipments/order/{ship_id}",token=shipping)
        if response[0]==200:
            break
        time.sleep(1)
    shipment=outcome("Shipping consumes duplicate RabbitMQ fixture",response,True)
    if response[0]==200 and "id" in shipment:
        all_status, all_shipments=call(8086,"/api/shipments",token=shipping)
        if all_status==200 and isinstance(all_shipments,list):
            print(json.dumps({"test":"Shipping duplicates count","count":sum(
                item.get("orderId")==ship_id for item in all_shipments)}),flush=True)
        outcome("Shipping PATCH with shipping identity",call(8086,f"/api/shipments/{shipment['id']}/status",
                "PATCH",{"status":"SHIPPED"},shipping),True)
        outcome("Orders state after Shipping callback",call(8084,f"/api/orders/{ship_id}",token=customer),True)
    cancel=fixture_order(user)
    outcome("Orders release stock with Keycloak token",call(8080,f"/api/orders/{cancel}/cancel",
            "POST",token=customer),True)

if __name__=="__main__":
    main()
