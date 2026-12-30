export const SESSION_KEY = "msoa-shop-session";
const STATE_KEY = "msoa-shop-oidc-state";
const clientId = import.meta.env.VITE_KEYCLOAK_CLIENT_ID || "msoa-frontend";
const issuer = import.meta.env.VITE_KEYCLOAK_ISSUER ||
  (["localhost", "127.0.0.1"].includes(location.hostname)
    ? "http://localhost:18181/realms/msoa"
    : "https://id.msoa.test/realms/msoa");
const endpoint = issuer + "/protocol/openid-connect";
const redirectUri = location.origin + "/login";
let renewing;
let callback;

const encode = (bytes) => btoa(String.fromCharCode(...bytes))
  .replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

export async function beginLogin(registration = false, destination = "/") {
  const verifier = encode(crypto.getRandomValues(new Uint8Array(32)));
  const state = encode(crypto.getRandomValues(new Uint8Array(24)));
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
  const safeDestination = typeof destination === "string" && /^\/(?!\/)/.test(destination)
    ? destination : "/";
  sessionStorage.setItem(STATE_KEY, JSON.stringify({ verifier, state, destination: safeDestination }));
  const params = new URLSearchParams({
    client_id: clientId, redirect_uri: redirectUri, response_type: "code", scope: "openid",
    state, code_challenge_method: "S256", code_challenge: encode(new Uint8Array(digest))
  });
  location.assign(endpoint + (registration ? "/registrations?" : "/auth?") + params);
}

async function exchange(fields) {
  const response = await fetch(endpoint + "/token", {
    method: "POST",
    body: new URLSearchParams({ client_id: clientId, ...fields }),
  });
  if (!response.ok) throw new Error("La session Keycloak a expiré. Reconnectez-vous.");
  const result = await response.json();
  if (!result.access_token) throw new Error("Jeton Keycloak absent.");
  const session = { token: result.access_token, refreshToken: result.refresh_token,
    idToken: result.id_token, expires: Date.now() + result.expires_in * 1000 };
  localStorage.setItem(SESSION_KEY, JSON.stringify(session));
  return session;
}

export async function completeLogin() {
  if (callback) return callback;
  const params = new URLSearchParams(location.search);
  if (!params.has("code") && !params.has("error")) return null;
  const pending = JSON.parse(sessionStorage.getItem(STATE_KEY) || "null");
  sessionStorage.removeItem(STATE_KEY);
  history.replaceState(null, "", "/login");
  if (!pending || pending.state !== params.get("state") || params.has("error")) {
    throw new Error("La connexion Keycloak n’a pas pu être validée.");
  }
  callback = exchange({ grant_type: "authorization_code", redirect_uri: redirectUri,
    code_verifier: pending.verifier, code: params.get("code") })
    .then(() => pending.destination).finally(() => { callback = undefined; });
  return callback;
}

export async function sessionToken() {
  const stored = JSON.parse(localStorage.getItem(SESSION_KEY) || "null");
  if (!stored?.token) return null;
  if (Date.now() < stored.expires - 15000) return stored.token;
  if (!stored.refreshToken) {
    localStorage.removeItem(SESSION_KEY);
    return null;
  }
  renewing ??= exchange({ grant_type: "refresh_token", refresh_token: stored.refreshToken })
    .catch(() => { localStorage.removeItem(SESSION_KEY); return null; })
    .finally(() => { renewing = undefined; });
  return (await renewing)?.token ?? null;
}

export function endSession() {
  const stored = JSON.parse(localStorage.getItem(SESSION_KEY) || "null");
  localStorage.removeItem(SESSION_KEY);
  const params = new URLSearchParams({
    client_id: clientId, post_logout_redirect_uri: location.origin + "/",
  });
  if (stored?.idToken) params.set("id_token_hint", stored.idToken);
  location.assign(endpoint + "/logout?" + params);
}
