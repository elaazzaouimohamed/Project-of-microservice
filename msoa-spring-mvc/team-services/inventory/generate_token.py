import os
import jwt
import sys
from datetime import datetime, timedelta, timezone

scope = sys.argv[1] if len(sys.argv) > 1 else "inventory:read"

payload = {
    "sub": "test-user",
    "iss": "msoa-auth",
    "aud": "inventory-service",
    "scope": scope,
    "exp": datetime.now(timezone.utc) + timedelta(hours=1)
}

print(jwt.encode(
    payload,
    os.environ["JWT_SECRET"],
    algorithm="HS256"
))
