import os
import threading
import time

import httpx


class ServiceToken:
    def __init__(self):
        self.endpoint = os.getenv("ORDERS_OAUTH_TOKEN_URL")
        self.lock = threading.Lock()
        self.token = None
        self.expires = 0

    def authorization(self):
        if not self.endpoint:
            return None
        with self.lock:
            if self.token and time.monotonic() < self.expires:
                return self.token
            response = httpx.post(self.endpoint, data={
                "grant_type": "client_credentials",
                "client_id": os.environ["ORDERS_OAUTH_CLIENT_ID"],
                "client_secret": os.environ["ORDERS_OAUTH_CLIENT_SECRET"],
            }, timeout=4)
            response.raise_for_status()
            token = response.json()
            self.token = "Bearer " + token["access_token"]
            self.expires = time.monotonic() + max(0, int(token["expires_in"]) - 15)
            return self.token
