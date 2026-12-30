"""Render the isolated kind replica lab from the project's Kubernetes resources."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import yaml

root = Path(__file__).resolve().parents[2]
registry = "mohamedelaazzaoui00/project-of-microservice"
version = "1.2.0"
apps = {"auth":"auth","catalog":"catalog","inventory":"inventory","order":"orders",
        "gateway":"gateway","payments":"payments","shipping":"shipping","dashboard":"analytics",
        "frontend":"frontend"}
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
    image_version = "1.2.1" if name in {"dashboard", "frontend"} else version
    container["image"] = f"{registry}:{apps[name]}-v{image_version}"
    container["imagePullPolicy"] = "IfNotPresent"
    container.setdefault("resources", {})["requests"] = {"cpu": "100m", "memory": "128Mi"}
    env(container, JAVA_TOOL_OPTIONS="-Xms24m -Xmx180m -XX:ActiveProcessorCount=2")
    if name == "frontend":
        container["command"] = ["/bin/sh", "-ec"]
        container["args"] = ["sed -i 's@localhost:18181@localhost:28181@g' /usr/share/nginx/html/assets/*.js; exec nginx -g 'daemon off;'"]


def test_resources():
    meta = {"namespace": "msoa", "name": "integration-check"}
    checks = {"apiVersion": "v1", "kind": "ConfigMap", "metadata": meta, "data": {
        name: (root / "integration" / name).read_text(encoding="utf8") for name in ("probe.py", "verify.py")
    }}
    endpoints = {5173:"frontend:80", 8181:"keycloak:8080", 8080:"gateway:8080", 8081:"auth:8081",
                 8082:"catalog:8082", 8083:"inventory:8083", 8084:"order:8084", 8085:"payments:8085",
                 8086:"shipping:8086", 8087:"dashboard:8087"}
    container = {"name":"verify", "image":"python:3.12-slim", "imagePullPolicy":"IfNotPresent",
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
        if client["clientId"] == "msoa-frontend":
            client["redirectUris"].append("http://localhost:25173/login")
            client["webOrigins"].append("http://localhost:25173")
            client["attributes"]["post.logout.redirect.uris"] += "##http://localhost:25173/"
    namespaced = {"namespace": "msoa"}
    infra = [{"apiVersion": "v1", "kind": "Secret",
              "metadata": {**namespaced, "name": "msoa-secrets"}, "stringData": keys}]
    workloads = []
    for doc in yaml.safe_load_all(original):
        kind = doc["kind"]
        name = doc["metadata"]["name"]
        if kind in ("Ingress", "HorizontalPodAutoscaler"):
            continue
        if kind == "Namespace":
            infra.insert(0, doc)
            continue
        if kind == "ConfigMap" and name.startswith("keycloak-realm-"):
            doc["data"]["realm.json"] = json.dumps(realm)
        if kind == "ConfigMap" and name == "msoa-urls":
            doc["data"]["JWT_ISSUER"] = issuer
        if kind == "Deployment" and name == "keycloak":
            container = doc["spec"]["template"]["spec"]["containers"][0]
            container["args"] = ["start-dev", "--import-realm"]
            env(container, KC_HOSTNAME="http://localhost:28181", JAVA_OPTS_KC_HEAP="-Xms96m -Xmx384m")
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
