import json
import urllib.request
import os

BASE_URL = "http://localhost:8087/api/inventory"
token = os.environ["SAGA_TOKEN"]

def call(path, body=None):
    data = json.dumps(body).encode() if body else None

    request = urllib.request.Request(
        BASE_URL + path,
        data=data,
        headers={
            "Content-Type": "application/json",
            "Authorization": "Bearer " + token
        }
    )

    with urllib.request.urlopen(request, timeout=30) as response:
        return json.loads(response.read())

body = {"items": [{"productId": 1, "quantity": 2}]}

initial = call("/1")
print("Stock initial :", initial)

reserved = False

try:
    result = call("/reserve", body)
    reserved = result.get("success", False)

    if not reserved:
        raise Exception("Reservation refusee")

    print("Reservation :", result)
    print("Stock apres reservation :", call("/1"))

    raise Exception("Echec simule de la commande")

except Exception as e:
    print("Erreur :", e)

    if reserved:
        print("Compensation :", call("/release", body))

final = call("/1")
print("Stock final :", final)

if reserved and initial == final:
    print("SAGA TEST : SUCCESS")
else:
    print("SAGA TEST : FAILED")
