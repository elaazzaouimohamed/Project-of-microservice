
import grpc

import inventory_pb2
import inventory_pb2_grpc


# Connexion au serveur Inventory
from pathlib import Path

certs = Path(__file__).parent / "certs"

credentials = grpc.ssl_channel_credentials(
    root_certificates=(certs / "ca.crt").read_bytes(),
    private_key=(certs / "client.key").read_bytes(),
    certificate_chain=(certs / "client.crt").read_bytes()
)

channel = grpc.secure_channel(
    "localhost:50051",
    credentials
)

# Création du Stub (client)
stub = inventory_pb2_grpc.InventoryServiceStub(channel)

# Préparer la demande
request = inventory_pb2.CheckRequest(
    items=[
        inventory_pb2.InventoryItem(
            productId=1,
            quantity=2
        )
    ]
)

# Appeler le service gRPC
response = stub.CheckAvailability(request)

print("Stock disponible :", response.available)

channel.close()

