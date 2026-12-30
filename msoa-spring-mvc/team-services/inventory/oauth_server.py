import os
import jwt
import secrets

from datetime import datetime, timedelta, timezone
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

app = FastAPI()

class TokenRequest(BaseModel):
    grant_type: str
    client_id: str
    client_secret: str
    scope: str = "inventory:read"

@app.post("/oauth/token")
def create_token(data: TokenRequest):

    if data.grant_type != "client_credentials":
        raise HTTPException(400, "unsupported_grant_type")

    expected_secret = os.getenv("OAUTH_CLIENT_SECRET")
    jwt_secret = os.getenv("JWT_SECRET")

    if not expected_secret or not jwt_secret:
        raise HTTPException(503, "Configuration missing")

    if (
        data.client_id != "external-inventory"
        or not secrets.compare_digest(
            data.client_secret.encode(),
            expected_secret.encode()
        )
    ):
        raise HTTPException(401, "invalid_client")

    allowed = {"inventory:read", "inventory:write"}
    requested = set(data.scope.split())

    if not requested or not requested.issubset(allowed):
        raise HTTPException(400, "invalid_scope")

    payload = {
        "sub": data.client_id,
        "iss": "msoa-auth",
        "aud": "inventory-service",
        "scope": data.scope,
        "exp": datetime.now(timezone.utc)
               + timedelta(minutes=15)
    }

    token = jwt.encode(
        payload,
        jwt_secret,
        algorithm="HS256"
    )

    return {
        "access_token": token,
        "token_type": "Bearer",
        "expires_in": 900,
        "scope": data.scope
    }
