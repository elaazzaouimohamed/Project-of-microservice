import { createRemoteJWKSet, jwtVerify, errors } from "jose";

function sendError(res, status, message) {
  return res.status(status).json({ message, status });
}

let verifier; // built on first use; jose caches the public keys (JWKS)

function getVerifier() {
  if (verifier) return verifier;

  const { JWT_ISSUER, JWT_AUDIENCE, JWT_JWKS_URI } = process.env;
  if (!JWT_ISSUER || !JWT_AUDIENCE || !JWT_JWKS_URI) return null;

  const jwks = createRemoteJWKSet(new URL(JWT_JWKS_URI));
  verifier = async token => {
    const { payload } = await jwtVerify(token, jwks, {
      issuer: JWT_ISSUER,
      audience: JWT_AUDIENCE,
      algorithms: ["RS256"], // refuses "none" and HS256 key confusion
      requiredClaims: ["exp", "sub"]
    });
    return payload;
  };
  return verifier;
}

// 401: who are you?
export async function authenticate(req, res, next) {
  const [, token] = /^Bearer\s+(\S+)$/i.exec(req.get("authorization") ?? "") ?? [];
  if (!token) {
    res.set("WWW-Authenticate", "Bearer");
    return sendError(res, 401, "Invalid or missing token.");
  }

  const verify = getVerifier();
  if (!verify) return sendError(res, 503, "Authentication is not configured.");

  try {
    const claims = await verify(token);
    req.user = {
      sub: claims.sub,
      // Keycloak puts roles in realm_access.roles; a custom Auth may use "roles".
      roles: claims.realm_access?.roles ?? claims.roles ?? [],
      scopes: String(claims.scope ?? "").split(" ").filter(Boolean)
    };
    return next();
  } catch (error) {
    const badToken =
      error instanceof errors.JOSEError && !(error instanceof errors.JWKSTimeout) &&
      error.code !== "ERR_JOSE_GENERIC";
    if (!badToken) {
      console.error("Token verification unavailable:", error.message);
      return sendError(res, 503, "Cannot verify tokens right now.");
    }
    res.set("WWW-Authenticate", 'Bearer error="invalid_token"');
    return sendError(res, 401, "Invalid or missing token.");
  }
}

// 403: are you allowed? ADMIN passes; SUPPLIER also needs the OAuth scope.
export function adminOrSupplier(scope) {
  return (req, res, next) => {
    const { roles, scopes } = req.user;
    if (roles.includes("ADMIN")) return next();
    if (roles.includes("SUPPLIER") && scopes.includes(scope)) return next();
    return sendError(res, 403, "Insufficient permissions.");
  };
}
