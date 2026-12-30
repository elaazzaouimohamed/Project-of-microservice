"""Preuve reproductible HTTP réel : deux serveurs temporaires, ports libres."""

import os
import socket
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import httpx


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def wait_ready(url, process):
    for _ in range(100):
        if process.poll() is not None:
            raise RuntimeError("Serveur arrêté au démarrage")
        try:
            if httpx.get(url, timeout=0.5).status_code == 200:
                return
        except httpx.RequestError:
            pass
        time.sleep(0.1)
    raise RuntimeError("Délai de démarrage dépassé")


def main():
    root = Path(__file__).parent
    processes = []
    with tempfile.TemporaryDirectory() as temp:
        try:
            orders_port, payments_port = free_port(), free_port()
            while payments_port == orders_port:
                payments_port = free_port()
            orders_url = f"http://127.0.0.1:{orders_port}"
            payments_url = f"http://127.0.0.1:{payments_port}"
            environment = {**os.environ, "ORDERS_URL": orders_url,
                           "AUTH_URL": "",
                           "PAYMENT_DB": str(Path(temp) / "smoke.db")}
            for module, port in [("demo_orders:app", orders_port), ("main:app", payments_port)]:
                processes.append(subprocess.Popen(
                    [sys.executable, "-m", "uvicorn", module, "--host", "127.0.0.1", "--port", str(port)],
                    cwd=root, env=environment, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                    creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)))
            wait_ready(orders_url + "/api/orders/order-123", processes[0])
            wait_ready(payments_url + "/health", processes[1])
            with httpx.Client(base_url=payments_url) as client:
                response = client.post("/api/payments", json={"orderId": "order-123", "method": "CARD"})
                assert response.status_code == 201, response.text
                payment = response.json()
                assert payment["status"] == "SUCCESS" and payment["amount"] == 249.9
                order = httpx.get(orders_url + "/api/orders/order-123").json()
                assert order["status"] == "PAID", order
                assert client.get("/api/payments/order/order-123").json() == payment
                duplicate = client.post("/api/payments", json={"orderId": "order-123", "method": "CARD"})
                assert duplicate.status_code == 409 and duplicate.json()["status"] == 409
                assert len(client.get("/api/payments").json()) == 1
                assert client.post("/api/payments", json={"orderId": "order-cancelled", "method": "CARD"}).status_code == 409
                print("OK HTTP reel : POST 201, SUCCESS, montant Orders 249.90, commande PAID.")
                print("OK HTTP reel : GET par commande, deuxieme paiement refuse (409), commande annulee refusee (409).")
                print("Dependance utilisee : demo_orders (double de test), pas le backend du binome.")
        finally:
            for process in reversed(processes):
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == "__main__":
    main()
