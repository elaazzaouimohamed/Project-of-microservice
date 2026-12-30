import json
import os
import tempfile
import time
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
import unittest
from pathlib import Path
from unittest.mock import patch

import httpx
import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from main import create_app
from storage import transaction
from test_payment import OrdersDouble


class DiscoveryTests(unittest.TestCase):
    def test_gateway_registration(self):
        seen = []
        received = threading.Event()

        class Gateway(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                seen.append((self.path, json.loads(self.rfile.read(int(self.headers["Content-Length"])))))
                self.send_response(204)
                self.end_headers()
                received.set()

        with HTTPServer(("127.0.0.1", 0), Gateway) as server, tempfile.TemporaryDirectory() as tmp:
            server.timeout = 8
            thread = threading.Thread(target=server.handle_request, daemon=True)
            thread.start()
            with patch.dict(os.environ, REGISTRY_URL=f"http://127.0.0.1:{server.server_port}",
                            REGISTRY_NAME="payments", PAYMENTS_ADDRESS="http://payments:8085"):
                with TestClient(create_app(Path(tmp) / "demo.db", orders_transport=httpx.MockTransport(OrdersDouble().handle))):
                    self.assertTrue(received.wait(8))
            thread.join(2)
        self.assertEqual(seen, [("/registry/register", {"name": "payments", "address": "http://payments:8085"})])


class ContractTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name) / "payments.db"
        self.orders = OrdersDouble()
        self.orders.order["userId"] = "customer"
        self.key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        env = patch.dict(os.environ, JWT_ISSUER="https://issuer.test",
                         JWKS_URL="https://issuer.test/keys", JWT_AUDIENCE="payments")
        with env:
            app = create_app(self.path, orders_transport=httpx.MockTransport(self.orders.handle))
        keys = patch("jwt.PyJWKClient.get_signing_key_from_jwt")
        keys.start().return_value.key = self.key.public_key()
        self.addCleanup(keys.stop)
        self.client = TestClient(app)
        self.client.__enter__()
        self.addCleanup(self.client.__exit__, None, None, None)

    def headers(self, scope="payments.read", **claims):
        payload = dict(sub="accountant", iss="https://issuer.test", aud="payments",
                       exp=int(time.time()) + 300, scope=scope)
        token = jwt.encode({**payload, **claims}, self.key, algorithm="RS256")
        return {"Authorization": "Bearer " + token}

    def test_reject_invalid_tokens(self):
        for headers in [{}, self.headers(exp=1), self.headers(aud="orders"),
                        self.headers(iss="unknown"), self.headers(nbf=int(time.time()) + 100)]:
            self.assertEqual(self.client.get("/api/payments", headers=headers).status_code, 401)
        self.assertEqual(self.client.get("/api/payments", headers=self.headers()).status_code, 200)

    def test_permissions_and_outbox(self):
        url = "/api/payments"
        body = {"orderId": "order-123", "method": "CARD"}
        self.assertEqual(self.client.post(url, json=body, headers=self.headers()).status_code, 403)
        self.assertEqual(self.client.post(url, json=body, headers=self.headers("payments.write")).status_code, 403)
        response = self.client.post(url, json=body, headers=self.headers("payments.write", sub="customer"))
        self.assertEqual(response.status_code, 201, response.text)
        refund = url + "/order/order-123/refund"
        self.assertEqual(self.client.post(refund, headers=self.headers()).status_code, 403)
        self.assertEqual(self.client.get(url, headers=self.headers()).json()[0]["status"], "SUCCESS")
        for _ in range(2):
            res = self.client.post(refund, headers=self.headers("payments.refund"))
            self.assertEqual(res.json()["status"], "REFUNDED")
        with transaction(self.path) as db:
            events = [json.loads(r["payload"]) for r in db.execute("SELECT payload FROM kafka_outbox ORDER BY id")]
            self.assertEqual([e["type"] for e in events], ["PaymentSucceeded", "PaymentRefunded"])
            self.assertEqual(events[0]["amount"], 249.9)
            shipments = list(db.execute("SELECT payload FROM rabbit_outbox"))
            self.assertEqual(len(shipments), 1)
            self.assertEqual(json.loads(shipments[0]["payload"])["type"], "ShipmentRequested")
