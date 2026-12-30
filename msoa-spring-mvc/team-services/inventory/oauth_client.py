import json
import urllib.request
from getpass import getpass

AUTH_URL = "http://127.0.0.1:8002/oauth/token"
API_URL = "http://localhost:8087/api/inventory"

def call_api(url, body=None, token=None):
    headers = {"Content-Type": "application/json"}

    if token:
        headers["Authorization"] = "Bearer " + token

    data = json.dumps(body).encode() if body is not None else None

    request = urllib.request.Request(
        url, data=data, headers=headers
    )

    with urllib.request.urlopen(request, timeout=10) as response:
        return json.loads(response.read())

# 1. Demander un access token
secret = getpass("Client secret : ")

auth = call_api(AUTH_URL, {
    "grant_type": "client_credentials",
    "client_id": "external-inventory",
    "client_secret": secret,
    "scope": "inventory:read inventory:write"
})

token = auth["access_token"]
print("Access token obtenu avec succes")

# 2. Consulter le stock
print("Stock initial :", call_api(
    API_URL + "/1", token=token
))

# 3. Reserver deux produits
body = {"items": [{"productId": 1, "quantity": 2}]}

print("Reservation :", call_api(
    API_URL + "/reserve", body, token
))

# 4. Restaurer le stock
print("Liberation :", call_api(
    API_URL + "/release", body, token
))

# 5. Verifier le stock final
print("Stock final :", call_api(
    API_URL + "/1", token=token
))
