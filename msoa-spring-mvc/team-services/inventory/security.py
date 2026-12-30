import os
from functools import lru_cache

import jwt
from fastapi import Depends, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

bearer = HTTPBearer(auto_error=False)


@lru_cache
def config():
    issuer = os.environ["JWT_ISSUER"]
    return issuer, os.getenv("JWT_AUDIENCE", "msoa-api"), jwt.PyJWKClient(os.environ["JWT_JWKS"], timeout=3)


def verify_token(credentials: HTTPAuthorizationCredentials | None = Depends(bearer)):
    if credentials is None:
        raise HTTPException(401, "Invalid or missing token.")
    try:
        issuer, audience, jwks = config()
        key = jwks.get_signing_key_from_jwt(credentials.credentials).key
        return jwt.decode(credentials.credentials, key, algorithms=["RS256"], issuer=issuer,
                          audience=audience, options={"require": ["sub", "exp", "iss", "aud"]})
    except (KeyError, jwt.PyJWKClientConnectionError) as error:
        raise HTTPException(503, "JWT validation is unavailable.") from error
    except jwt.PyJWTError as error:
        raise HTTPException(401, "Invalid or missing token.") from error


def require_write(payload=Depends(verify_token)):
    roles = payload.get("realm_access", {}).get("roles", [])
    scopes = payload.get("scope", "").split()
    if "ORDERS" not in roles and "inventory.write" not in scopes:
        raise HTTPException(403, "Access denied.")
    return payload


def require_read(payload=Depends(verify_token)):
    return payload
