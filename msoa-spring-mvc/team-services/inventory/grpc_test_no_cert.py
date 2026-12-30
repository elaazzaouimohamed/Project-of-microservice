import grpc
from pathlib import Path
import inventory_pb2
import inventory_pb2_grpc

certs = Path(__file__).parent / "certs"

credentials = grpc.ssl_channel_credentials(
    root_certificates=(certs / "ca.crt").read_bytes()
)

channel = grpc.secure_channel(
    "localhost:50051", credentials
)

stub = inventory_pb2_grpc.InventoryServiceStub(channel)

try:
    response = stub.CheckAvailability(
        inventory_pb2.CheckRequest(), timeout=5
    )
    print("ECHEC : connexion acceptee")
except grpc.RpcError as e:
    print("Connexion refusee :", e.code())
finally:
    channel.close()
