import os
import ssl

import jwt
from fastapi import HTTPException


class Access:
    def __init__(self):
        self.issuer = os.getenv("JWT_ISSUER")
        self.audience = os.getenv("JWT_AUDIENCE", "payments")
        self.keys = None
        if self.issuer:
            self.keys = jwt.PyJWKClient(os.environ["JWKS_URL"], timeout=4)
        elif os.getenv("REQUIRE_JWT", "false").lower() == "true":
            raise RuntimeError("JWT_ISSUER required")

    def check(self, header, permission):
        parts = header.split()
        if len(parts) != 2 or parts[0].lower() != "bearer":
            raise HTTPException(401, "Missing bearer token")
        try:
            key = self.keys.get_signing_key_from_jwt(parts[1]).key
            claims = jwt.decode(parts[1], key, algorithms=["RS256"], audience=self.audience,
                                issuer=self.issuer, options={"require": ["exp", "iss", "aud", "sub"]})
        except jwt.PyJWKClientConnectionError:
            raise HTTPException(503, "Signing keys unavailable") from None
        except jwt.PyJWTError:
            raise HTTPException(401, "Invalid access token") from None
        scopes = claims.get("scope", "")
        if not isinstance(scopes, str) or permission not in scopes.split():
            raise HTTPException(403, "Missing permission")
        return claims


def orders_tls(url):
    if not os.getenv("ORDERS_CA"):
        return True
    if not url.startswith("https://"):
        raise RuntimeError("Orders mTLS requires HTTPS")
    ctx = ssl.create_default_context(cafile=os.environ["ORDERS_CA"])
    ctx.load_cert_chain(os.environ["ORDERS_CERT"], os.environ["ORDERS_KEY"])
    return ctx
