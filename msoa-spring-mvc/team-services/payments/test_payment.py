import json
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import httpx
from fastapi.testclient import TestClient
from main import create_app


class OrdersDouble:
    def __init__(self):
        self.order = {
            "id": "order-123",
            "total": 249.90,
            "status": "PENDING_PAYMENT",
            "customer": {"name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca"},
        }
        self.calls = []
        self.patches = 0
        self.get_error = None
        self.patch_error = None
        self.auth_error = None

    def handle(self, request):
        self.calls.append(request)
        if request.url.path == "/api/auth/me":
            return httpx.Response(self.auth_error or 200, json={"id": "user-1"})
        if request.method == "GET":
            if isinstance(self.get_error, Exception):
                raise self.get_error
            if self.get_error:
                return httpx.Response(self.get_error, json={"message": "Orders error"})
            return httpx.Response(200, json=self.order)
        if request.method == "PATCH":
            self.patches += 1
            assert request.url.path == "/api/orders/order-123/status"
            assert json.loads(request.content) == {"status": "PAID"}
            if self.patch_error == "timeout_after_commit":
                self.order["status"] = "PAID"
                raise httpx.ReadTimeout("Lost response", request=request)
            if self.patch_error == "timeout_before_commit":
                raise httpx.ReadTimeout("No response", request=request)
            if self.patch_error == "bad_response":
                return httpx.Response(200, json={"status": "PENDING_PAYMENT"})
            if self.patch_error:
                return httpx.Response(self.patch_error, json={"message": "Refused"})
            self.order["status"] = "PAID"
            return httpx.Response(200, json=self.order)
        raise AssertionError(request.method)


class PaymentTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.database = Path(self.temp.name) / "payments.db"
        self.orders = OrdersDouble()
        self.transport = httpx.MockTransport(self.orders.handle)
        self.client = TestClient(create_app(self.database, "http://orders.test", self.transport))
        self.client.__enter__()
        self.addCleanup(self.temp.cleanup)
        self.addCleanup(self.client.__exit__, None, None, None)

    def pay(self, method="CARD", **kwargs):
        return self.client.post("/api/payments", json={"orderId": "order-123", "method": method}, **kwargs)

    def error(self, response, status):
        self.assertEqual(response.status_code, status, response.text)
        self.assertEqual(set(response.json()), {"message", "status"})
        self.assertEqual(response.json()["status"], status)
        self.assertIsInstance(response.json()["message"], str)

    def test_success_contract_and_orders_patch(self):
        response = self.pay()
        self.assertEqual(response.status_code, 201, response.text)
        payment = response.json()
        self.assertEqual(set(payment), {"id", "orderId", "amount", "method", "status", "createdAt"})
        self.assertEqual(payment["amount"], 249.90)
        self.assertIsInstance(payment["amount"], (int, float))
        self.assertEqual(payment["status"], "SUCCESS")
        self.assertTrue(payment["createdAt"].endswith("Z"))
        self.assertEqual(self.orders.order["status"], "PAID")
        self.assertEqual(self.orders.patches, 1)
        self.assertEqual(self.client.get("/api/payments").json(), [payment])
        self.assertEqual(self.client.get("/api/payments/order/order-123").json(), payment)

    def test_cash_method(self):
        self.assertEqual(self.pay("CASH").json()["method"], "CASH")

    def test_duplicate_is_409(self):
        self.pay()
        response = self.pay()
        self.error(response, 409)
        self.assertEqual(response.json()["message"], "Payment already attempted for this order.")
        self.error(self.pay("CASH"), 409)
        self.assertEqual(self.orders.patches, 1)

    def test_concurrent_payment_only_once(self):
        with ThreadPoolExecutor(max_workers=2) as executor:
            results = list(executor.map(lambda _: self.pay(), range(2)))
        self.assertEqual(sorted(result.status_code for result in results), [201, 409])
        self.assertEqual(self.orders.patches, 1)
        self.assertEqual(len(self.client.get("/api/payments").json()), 1)

    def test_persistence_after_restart(self):
        payment = self.pay().json()
        with TestClient(create_app(self.database, "http://orders.test", self.transport)) as restarted:
            self.assertEqual(restarted.get("/api/payments/order/order-123").json(), payment)

    def test_missing_payment_is_404(self):
        self.error(self.client.get("/api/payments/order/unknown"), 404)

    def test_validation_is_400_and_method_required(self):
        for body in [{}, {"orderId": "X"}, {"orderId": " ", "method": "CARD"},
                     {"orderId": "X", "method": "card"}, {"orderId": "X", "method": "PAYPAL"},
                     {"orderId": "X", "method": "CARD", "amount": 1},
                     {"orderId": "X", "method": "CARD", "status": "SUCCESS"}]:
            with self.subTest(body=body):
                self.error(self.client.post("/api/payments", json=body), 400)
        self.assertEqual(self.orders.calls, [])

    def test_malformed_json_is_400(self):
        self.error(self.client.post("/api/payments", content='{', headers={"Content-Type": "application/json"}), 400)

    def test_ineligible_orders(self):
        for status in ["PAID", "CANCELLED", "SHIPPED", "DELIVERED"]:
            self.orders.order["status"] = status
            self.error(self.pay(), 409)
        self.assertEqual(self.orders.patches, 0)
        self.assertEqual(self.client.get("/api/payments").json(), [])

    def test_orders_missing_or_denied(self):
        for status in [404, 401, 403]:
            self.orders.get_error = status
            self.error(self.pay(), status)

    def test_orders_unavailable_and_slow_are_503(self):
        for error in [httpx.ConnectError("offline"), httpx.ReadTimeout("timeout")]:
            self.orders.get_error = error
            self.error(self.pay(), 503)
        self.assertEqual(self.client.get("/api/payments").json(), [])

    def test_orders_server_error_is_502(self):
        self.orders.get_error = 500
        self.error(self.pay(), 502)

    def test_invalid_total(self):
        for value in [None, -1, "NaN", "Infinity", "invalid"]:
            self.orders.order["total"] = value
            self.error(self.pay(), 502)
        self.assertEqual(self.orders.patches, 0)

    def test_zero_total_allowed_by_contract(self):
        self.orders.order["total"] = 0
        self.assertEqual(self.pay().json()["amount"], 0)

    def test_patch_rejected_sets_failed(self):
        self.orders.patch_error = 409
        self.error(self.pay(), 502)
        self.assertEqual(self.client.get("/api/payments/order/order-123").json()["status"], "FAILED")
        self.assertEqual(self.client.get("/api/payments").json()[0]["status"], "FAILED")
        self.error(self.pay(), 409)

    def test_patch_must_confirm_paid(self):
        self.orders.patch_error = "bad_response"
        self.error(self.pay(), 502)
        self.assertEqual(self.client.get("/api/payments/order/order-123").json()["status"], "FAILED")

    def test_timeout_after_commit_reconciles_without_replay(self):
        self.orders.patch_error = "timeout_after_commit"
        self.assertEqual(self.pay().status_code, 201)
        self.assertEqual(self.orders.order["status"], "PAID")
        self.assertEqual(self.client.get("/api/payments/order/order-123").json()["status"], "SUCCESS")
        self.error(self.pay(), 409)
        self.assertEqual(self.orders.patches, 1)

    def test_timeout_before_commit_stays_pending(self):
        self.orders.patch_error = "timeout_before_commit"
        self.error(self.pay(), 503)
        self.assertEqual(self.orders.order["status"], "PENDING_PAYMENT")
        self.assertEqual(self.client.get("/api/payments/order/order-123").json()["status"], "PENDING")

    def test_retry_pending_reuses_payment(self):
        self.orders.patch_error = "timeout_before_commit"
        self.error(self.pay(), 503)
        original = self.client.get("/api/payments").json()[0]
        self.orders.patch_error = None
        response = self.pay()
        self.assertEqual(response.status_code, 201)
        self.assertEqual(response.json()["id"], original["id"])

    def test_authorization_forwarded_to_orders(self):
        self.assertEqual(self.pay(headers={"Authorization": "Bearer demo-token"}).status_code, 201)
        self.assertTrue(all(call.headers.get("authorization") == "Bearer demo-token" for call in self.orders.calls))

    def test_optional_auth_validation(self):
        with TestClient(create_app(self.database, "http://orders.test", self.transport, "http://auth.test")) as client:
            self.error(client.get("/api/payments"), 401)
            self.orders.auth_error = 401
            self.error(client.get("/api/payments", headers={"Authorization": "Bearer invalid"}), 401)
            self.orders.auth_error = None
            self.assertEqual(client.get("/api/payments", headers={"Authorization": "Bearer valid"}).status_code, 200)

    def test_cors_vite_and_error_format(self):
        response = self.client.options("/api/payments", headers={
            "Origin": "http://localhost:5173", "Access-Control-Request-Method": "POST",
            "Access-Control-Request-Headers": "content-type,authorization"})
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers["access-control-allow-origin"], "http://localhost:5173")
        error = self.client.post("/api/payments", json={}, headers={"Origin": "http://localhost:5173"})
        self.assertEqual(error.headers["access-control-allow-origin"], "http://localhost:5173")
        self.error(error, 400)

    def test_unknown_route_error_format(self):
        self.error(self.client.get("/unknown"), 404)


if __name__ == "__main__":
    unittest.main()
