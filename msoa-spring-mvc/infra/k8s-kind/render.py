"""Render the isolated kind replica lab from the project's Kubernetes resources."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import yaml

root = Path(__file__).resolve().parents[2]
image = "mohamedelaazzaoui00/project-of-microservice:complete-v1.1.0"
apps = {
    "auth": "exec java -jar /srv/auth.jar",
    "catalog": "cd /srv/catalog; node src/seed-if-empty.js; exec node src/server.js",
    "inventory": "cd /srv/inventory/inventory-backend; exec python start.py",
    "order": "exec java -jar /app/orders.jar",
    "gateway": "exec java -jar /app/gateway.jar",
    "payments": "cd /srv/payments; exec python -m uvicorn main:app --host 0.0.0.0 --port 8085",
    "shipping": "exec java -jar /srv/shipping.jar",
    "dashboard": "exec java -jar /srv/analytics/analytics-1.0.0.jar",
    "frontend": "sed -i 's@localhost:18181@localhost:28181@g' /srv/frontend/assets/*.js; exec nginx -c /etc/msoa/nginx.conf -g 'daemon off;'",
}
issuer = "http://localhost:28181/realms/msoa"
jwks = "http://keycloak:8080/realms/msoa/protocol/openid-connect/certs"
oauth = "http://keycloak:8080/realms/msoa/protocol/openid-connect/token"


def env(container, **values):
    names = set(values)
    container["env"] = [item for item in container.get("env", []) if item["name"] not in names]
    container["env"] += [{"name": name, "value": str(value)} for name, value in values.items()]


def secret(container, name, key):
    container.setdefault("env", []).append({"name": name, "valueFrom": {
        "secretKeyRef": {"name": "msoa-secrets", "key": key}}})


def configure(doc):
    name = doc["metadata"]["name"]
    container = doc["spec"]["template"]["spec"]["containers"][0]
    pod = doc["spec"]["template"]["spec"]
    container["image"] = image
    container["imagePullPolicy"] = "IfNotPresent"
    container["command"] = ["bash", "-ec"]
    container["args"] = [apps[name]]
    env(container, JAVA_TOOL_OPTIONS="-Xms24m -Xmx180m -XX:ActiveProcessorCount=2")
    if name == "auth":
        env(container, SPRING_PROFILES_ACTIVE="keycloak", KEYCLOAK_ISSUER_URI=issuer, KEYCLOAK_JWK_SET_URI=jwks)
    elif name == "catalog":
        env(container, JWT_JWKS_URI=jwks)
    elif name == "inventory":
        env(container, DB_HOST="postgres", DB_PORT=5432, DB_NAME="inventory_db", KAFKA_SERVER="kafka:29092",
            INVENTORY_GRPC_PLAINTEXT="true", PYTHONPATH="/opt/python/inventory")
    elif name == "order":
        secret(container, "SERVICES_OAUTH_CLIENT_SECRET", "orders-client")
        env(container, INVENTORY_STOCK_IDEMPOTENT="true", SERVICES_OAUTH_TOKEN_URL=oauth,
            SERVICES_OAUTH_CLIENT_ID="msoa-orders-internal")
    elif name == "payments":
        secret(container, "ORDERS_OAUTH_CLIENT_SECRET", "payments-client")
        env(container, PYTHONPATH="/opt/python/payments",
            DATABASE_URL="postgresql://payments:$(DB_PASSWORD)@postgres:5432/payments_db",
            ORDERS_URL="http://order:8084", RABBITMQ_URL="amqp://lab:$(SPRING_RABBITMQ_PASSWORD)@rabbitmq:5672/",
            JWKS_URL=jwks, KAFKA_CONSUME_ORDER_CANCELLED="true", REQUIRE_JWT="true",
            ORDERS_OAUTH_TOKEN_URL=oauth, ORDERS_OAUTH_CLIENT_ID="msoa-payments-internal")
    elif name == "shipping":
        secret(container, "SHIPPING_ORDERS_OAUTH_CLIENT_SECRET", "shipping-client")
        env(container, SPRING_PROFILES_ACTIVE="lab", SHIPPING_SECURITY_MODE="jwt", SHIPPING_SECURITY_ISSUER=issuer,
            SHIPPING_SECURITY_JWKS=jwks, SHIPPING_SECURITY_AUDIENCE="msoa-api",
            SHIPPING_ORDERS_OAUTH_TOKEN_URL=oauth, SHIPPING_ORDERS_OAUTH_CLIENT_ID="msoa-shipping-internal")
    elif name == "frontend":
        container["volumeMounts"] = [{"name": "nginx", "mountPath": "/etc/msoa", "readOnly": True}]
        pod["volumes"] = [{"name": "nginx", "configMap": {"name": "lab-nginx"}}]


def test_resources():
    meta = {"namespace": "msoa", "name": "integration-check"}
    checks = {"apiVersion": "v1", "kind": "ConfigMap", "metadata": meta, "data": {
        name: (root / "integration" / name).read_text(encoding="utf8") for name in ("probe.py", "verify.py")
    }}
    endpoints = {5173:"frontend:80", 8181:"keycloak:8080", 8080:"gateway:8080", 8081:"auth:8081",
                 8082:"catalog:8082", 8083:"inventory:8083", 8084:"order:8084", 8085:"payments:8085",
                 8086:"shipping:8086", 8087:"dashboard:8087"}
    container = {"name":"verify", "image":image, "imagePullPolicy":"IfNotPresent",
                 "command":["python","-u","/tests/verify.py"],
                 "volumeMounts":[{"name":"test", "mountPath":"/tests", "readOnly":True}]}
    env(container, MSOA_TEST_ENDPOINTS=json.dumps({port:f"http://{name}" for port,name in endpoints.items()}))
    secret(container,"MSOA_TEST_ORDERS_SECRET","orders-client")
    job = {"apiVersion":"batch/v1","kind":"Job","metadata":meta,"spec":{"backoffLimit":0,
           "template":{"spec":{"restartPolicy":"Never","containers":[container],
           "volumes":[{"name":"test","configMap":{"name":"integration-check"}}]}}}}
    return [checks,job]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="private directory for the generated lab files")
    path = parser.parse_args().directory
    path.mkdir(parents=True, exist_ok=True)
    original = subprocess.check_output(["kubectl", "kustomize", str(root / "infra/k8s")], encoding="utf8")
    password_file = path / "passwords.json"
    if password_file.exists():
        keys = json.loads(password_file.read_text())
    else:
        keys = {name: secrets.token_hex(18) for name in (
            "postgres", "auth", "inventory", "orders", "payments", "shipping", "dashboard", "keycloak",
            "keycloak-admin", "mongo-root", "catalog", "rabbitmq", "orders-client", "payments-client", "shipping-client")}
        password_file.write_text(json.dumps(keys))
    realm = json.loads((root / "integration/realm.json").read_text(encoding="utf8"))
    for client in realm["clients"]:
        for name in ("orders", "payments", "shipping"):
            if client["clientId"] == f"msoa-{name}-internal":
                client["secret"] = keys[name + "-client"]
        if client["clientId"] == "msoa-frontend":
            client["redirectUris"].append("http://localhost:25173/login")
            client["webOrigins"].append("http://localhost:25173")
            client["attributes"]["post.logout.redirect.uris"] += "##http://localhost:25173/"
    namespaced = {"namespace": "msoa"}
    infra = [{"apiVersion": "v1", "kind": "Secret",
              "metadata": {**namespaced, "name": "msoa-secrets"}, "stringData": keys}]
    workloads = [{"apiVersion": "v1", "kind": "ConfigMap",
                  "metadata": {**namespaced, "name": "lab-nginx"},
                  "data": {"nginx.conf": (root / "integration/nginx.conf").read_text()
                           .replace("listen 5173", "listen 80").replace("127.0.0.1:8080", "gateway:8080")}}]
    for doc in yaml.safe_load_all(original):
        kind = doc["kind"]
        name = doc["metadata"]["name"]
        if kind in ("Ingress", "HorizontalPodAutoscaler"):
            continue
        if kind == "Namespace":
            infra.insert(0, doc)
            continue
        if kind == "ConfigMap" and name.startswith("keycloak-realm-"):
            doc["kind"] = "Secret"
            doc["stringData"] = {"realm.json": json.dumps(realm)}
            doc.pop("data", None)
        if kind == "ConfigMap" and name.startswith("orders-schema-"):
            doc["data"]["inventory.sql"] = (root / "integration/inventory.sql").read_text()
        if kind == "ConfigMap" and name.startswith("postgres-init-"):
            doc["data"]["postgres-init.sh"] += (
                "\npsql -v ON_ERROR_STOP=1 -U inventory -d inventory_db -f /bootstrap/inventory.sql\n")
        if kind == "ConfigMap" and name == "msoa-urls":
            doc["data"]["JWT_ISSUER"] = issuer
        if kind == "Deployment" and name == "keycloak":
            container = doc["spec"]["template"]["spec"]["containers"][0]
            container["args"] = ["start-dev", "--import-realm"]
            env(container, KC_HOSTNAME="http://localhost:28181", JAVA_OPTS_KC_HEAP="-Xms96m -Xmx384m")
            for volume in doc["spec"]["template"]["spec"]["volumes"]:
                if volume["name"] == "realm":
                    volume["secret"] = {"secretName": volume.pop("configMap")["name"]}
        if kind == "Deployment" and name == "kafka":
            env(doc["spec"]["template"]["spec"]["containers"][0], KAFKA_HEAP_OPTS="-Xms128m -Xmx256m")
        if kind == "Deployment" and name in apps:
            configure(doc)
            workloads.append(doc)
        else:
            infra.append(doc)
    for name, docs in (("infrastructure.yaml", infra), ("applications.yaml", workloads), ("test.yaml", test_resources())):
        (path / name).write_text(yaml.safe_dump_all(docs, sort_keys=False), encoding="utf8")


if __name__ == "__main__":
    main()
