"""Control test for the published Payments image with its supported token-file setting."""
import os
from pathlib import Path
import subprocess
import time

from probe import call, claim, fixture_order, outcome, token

customer = token("msoa-lab")
technical = token("msoa-payments")
shipping = token("msoa-shipping")
if not all((customer, technical, shipping)):
    raise SystemExit("Keycloak test users unavailable")

path = Path("/run/msoa/payment-control-token")
path.write_text(technical)
path.chmod(0o600)
password = Path("/var/lib/msoa/db-password").read_text().strip()
issuer = claim(customer, "iss")
env = dict(os.environ, PYTHONPATH="/opt/python/payments",
    DATABASE_URL=f"postgresql://payments:{password}@127.0.0.1:5432/payments_db",
    ORDERS_URL="http://127.0.0.1:8084", ORDERS_TOKEN_FILE=str(path),
    RABBITMQ_URL="amqp://guest:guest@127.0.0.1:5672/",
    KAFKA_BOOTSTRAP_SERVERS="127.0.0.1:29092", KAFKA_CONSUME_ORDER_CANCELLED="false",
    JWT_ISSUER=issuer, JWT_AUDIENCE="msoa-api", REQUIRE_JWT="true",
    JWKS_URL="http://127.0.0.1:8181/realms/msoa/protocol/openid-connect/certs")
with open("/run/msoa/payment-control.log", "w") as log:
    app = subprocess.Popen(["python", "-m", "uvicorn", "main:app", "--host", "127.0.0.1", "--port", "18085"],
                           cwd="/srv/payments", env=env, stdout=log, stderr=log)
    try:
        for _ in range(30):
            if call(18085,"/health")[0] == 200:
                break
            if app.poll() is not None:
                raise SystemExit("Configured Payments did not start")
            time.sleep(1)
        order_id = fixture_order(claim(customer,"sub"))
        outcome("Payments with technical callback token",call(18085,"/api/payments","POST",
                {"orderId":order_id,"method":"CARD"},customer),True)
        for _ in range(20):
            shipment = call(8086,f"/api/shipments/order/{order_id}",token=shipping)
            if shipment[0] == 200:
                break
            time.sleep(1)
        outcome("Shipping from actual Payments RabbitMQ outbox",shipment,True)
        for _ in range(15):
            events=call(8087,f"/api/analytics/events?orderId={order_id}")
            if events[0]==200 and any(e.get("type")=="PaymentSucceeded" for e in events[1]):
                break
            time.sleep(1)
        outcome("Analytics from actual Payments Kafka outbox",events,True)
    finally:
        app.terminate()
        app.wait(timeout=10)
        path.unlink(missing_ok=True)
