import os
from concurrent import futures
from pathlib import Path

import grpc

import inventory_pb2
import inventory_pb2_grpc
from database import get_connection


class InventoryService(inventory_pb2_grpc.InventoryServiceServicer):
    def CheckAvailability(self, request, context):
        try:
            product_id = int(request.productId)
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid productId.")
        if not 0 < product_id <= 2147483647 or request.quantity <= 0:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid productId or quantity.")
        with get_connection() as db:
            stock = db.execute("SELECT quantity FROM stock WHERE product_id = %s", (product_id,)).fetchone()
        if stock is None:
            context.abort(grpc.StatusCode.NOT_FOUND, "Unknown product.")
        quantity = stock["quantity"]
        return inventory_pb2.AvailabilityResponse(available=quantity >= request.quantity, availableQuantity=quantity)


def serve():
    server = grpc.server(futures.ThreadPoolExecutor(max_workers=10))
    inventory_pb2_grpc.add_InventoryServiceServicer_to_server(InventoryService(), server)
    certs = Path(os.getenv("INVENTORY_TLS_DIR", str(Path(__file__).parent / "certs")))
    if os.getenv("INVENTORY_GRPC_PLAINTEXT", "false") == "true":
        server.add_insecure_port("[::]:50051")
    else:
        credentials = grpc.ssl_server_credentials(
            [((certs / "server.key").read_bytes(), (certs / "server.crt").read_bytes())],
            root_certificates=(certs / "ca.crt").read_bytes(), require_client_auth=True)
        server.add_secure_port("[::]:50051", credentials)
    server.start()
    server.wait_for_termination()


if __name__ == "__main__":
    serve()
