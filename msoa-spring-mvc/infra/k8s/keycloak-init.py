"""Generate the local Keycloak realm using the service credentials from Compose."""
import json
import os
from pathlib import Path

realm = json.loads(Path("/input/realm.json").read_text())
for name in ("orders", "payments", "shipping"):
    client = next(client for client in realm["clients"] if client["clientId"] == f"msoa-{name}-internal")
    client["secret"] = os.environ[f"MSOA_{name.upper()}_SECRET"]
Path("/output/msoa-realm.json").write_text(json.dumps(realm))
