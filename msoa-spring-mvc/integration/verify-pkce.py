"""Check browser-facing Keycloak Authorization Code with PKCE on the local lab."""
import base64
import hashlib
from html.parser import HTMLParser
from http.cookiejar import CookieJar, DefaultCookiePolicy
import json
import secrets
from urllib.error import HTTPError
from urllib.parse import parse_qs, urlencode, urljoin, urlparse
from urllib.request import build_opener, HTTPRedirectHandler, HTTPCookieProcessor, Request

issuer = "http://localhost:18181/realms/msoa"
frontend = "http://localhost:15173"
callback = frontend + "/login"
client_id = "msoa-frontend"
realm = issuer + "/protocol/openid-connect"

class CaptureCallback(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if newurl.startswith(callback + "?"):
            return None
        return super().redirect_request(req, fp, code, msg, headers, newurl)

class LoginForm(HTMLParser):
    action = None

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == "form" and values.get("id") == "kc-form-login":
            self.action = values["action"]

# Match the browser rule that treats HTTP localhost as a trustworthy origin.
cookies = CookieJar(policy=DefaultCookiePolicy(secure_protocols=("https", "http")))
opener = build_opener(HTTPCookieProcessor(cookies), CaptureCallback())
verifier = secrets.token_urlsafe(32)
challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
state = secrets.token_urlsafe(24)
params = urlencode({"client_id":client_id, "redirect_uri":callback, "response_type":"code",
                    "scope":"openid", "state":state, "code_challenge_method":"S256",
                    "code_challenge":challenge})

with opener.open(realm + "/auth?" + params, timeout=10) as response:
    form = LoginForm()
    form.feed(response.read().decode())
    action = urljoin(response.geturl(), form.action or "")
assert form.action and action.startswith(issuer + "/"), "Keycloak login form missing"
try:
    opener.open(action, urlencode({"username":"msoa-lab","password":"msoa-local-test-only"}).encode(), timeout=10)
except HTTPError as result:
    assert result.code in (302,303), f"Keycloak unexpected login response {result.code}"
    params = parse_qs(urlparse(result.headers["Location"]).query)
else:
    raise AssertionError("Keycloak did not redirect after login")
assert params.get("state") == [state] and "code" in params, "OIDC callback did not return a matching state and code"
with opener.open(realm+"/token", urlencode({"client_id":client_id,"redirect_uri":callback,
                "grant_type":"authorization_code","code":params["code"][0],"code_verifier":verifier}).encode(),
                timeout=10) as response:
    access_token=json.load(response)["access_token"]
with opener.open(Request(frontend + "/backend/api/auth/me",
                         headers={"Authorization":"Bearer "+access_token}),timeout=10) as response:
    assert response.status==200 and json.load(response)["id"]
print("PASS: Keycloak login, Authorization Code, PKCE S256 and frontend-to-Auth proxy.")
