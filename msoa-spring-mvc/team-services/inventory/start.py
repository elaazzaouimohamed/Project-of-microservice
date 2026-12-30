import os
from pathlib import Path
import ssl
import subprocess
import sys
from threading import Thread

import uvicorn


def main():
    transport = {}
    if os.getenv("INVENTORY_REST_MTLS", "false") == "true":
        certs = Path(os.getenv("INVENTORY_TLS_DIR", str(Path(__file__).parent / "certs")))
        transport = {
            "ssl_keyfile": str(certs / "server.key"),
            "ssl_certfile": str(certs / "server.crt"),
            "ssl_ca_certs": str(certs / "ca.crt"),
            "ssl_cert_reqs": ssl.CERT_REQUIRED,
        }
    server = uvicorn.Server(uvicorn.Config("main:app", host="0.0.0.0", port=8083, **transport))
    child = subprocess.Popen([sys.executable, "grpc_server.py"])

    def watch_grpc():
        child.wait()
        server.should_exit = True

    watcher = Thread(target=watch_grpc, daemon=True)
    watcher.start()
    try:
        server.run()
    finally:
        if child.poll() is None:
            child.terminate()
        watcher.join(timeout=5)
    return 1 if child.returncode not in (0, -15) else 0


if __name__ == "__main__":
    raise SystemExit(main())
