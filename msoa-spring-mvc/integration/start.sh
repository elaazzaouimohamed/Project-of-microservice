#!/usr/bin/env bash
set -Eeuo pipefail
umask 027

run=/run/msoa
data=/var/lib/msoa
mkdir -p "$run" "$data/postgres" "$data/mongo" "$data/kafka"
chmod 755 "$data"
pids=()
stop() {
    trap - EXIT TERM INT
    if (("${#pids[@]}")); then
        kill -TERM "${pids[@]}" 2>/dev/null || true
        wait "${pids[@]}" 2>/dev/null || true
    fi
}
trap stop EXIT
trap 'exit 0' TERM INT

spawn() {
    local name=$1
    shift
    ("$@") > "$run/$name.log" 2>&1 &
    pids+=("$!")
}
await() {
    local label=$1
    shift
    for i in {1..75}; do
        if "$@" >/dev/null 2>&1; then return; fi
        sleep 1
    done
    echo "Startup timeout: $label" >&2
    return 1
}
tcp() { (echo > "/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
pg=$(find /usr/lib/postgresql -path '*/bin/initdb' -print -quit)
pg=${pg%/initdb}
if [[ ! -f "$data/db-password" ]]; then
    openssl rand -hex 20 > "$data/db-password"
    chmod 600 "$data/db-password"
fi
db_password=$(cat "$data/db-password")
for service in orders payments shipping; do
    if [[ ! -f "$data/$service-client-secret" ]]; then
        openssl rand -hex 24 > "$data/$service-client-secret"
        chmod 600 "$data/$service-client-secret"
    fi
done
orders_secret=$(cat "$data/orders-client-secret")
payments_secret=$(cat "$data/payments-client-secret")
shipping_secret=$(cat "$data/shipping-client-secret")
chown -R postgres:postgres "$data/postgres"
if [[ ! -e "$data/postgres/PG_VERSION" ]]; then
    runuser -u postgres -- "$pg/initdb" -D "$data/postgres" -A trust > "$run/initdb.log"
fi
spawn postgres runuser -u postgres -- "$pg/postgres" -D "$data/postgres" -h 127.0.0.1
await postgres pg_isready -q -h 127.0.0.1
for db in auth orders inventory payments shipping analytics keycloak; do
    if ! runuser -u postgres -- psql -Atqc "SELECT 1 FROM pg_roles WHERE rolname='$db'" | grep -qx 1; then
        runuser -u postgres -- psql -v ON_ERROR_STOP=1 -c "CREATE ROLE $db LOGIN PASSWORD '$db_password'" > /dev/null
        runuser -u postgres -- createdb -O "$db" "${db}_db"
    fi
done
psql -h 127.0.0.1 -U inventory -d inventory_db -v ON_ERROR_STOP=1 -f /opt/msoa/inventory.sql > /dev/null

spawn mongo mongod --bind_ip 127.0.0.1 --dbpath "$data/mongo"
spawn rabbit env RABBITMQ_NODENAME=rabbit@localhost RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS='+S 2:2' rabbitmq-server
export KAFKA_HEAP_OPTS='-Xms128m -Xmx256m'
/opt/kafka/bin/kafka-storage.sh format --ignore-formatted -t MkU3OEVBNTcwNTJENDM2Qk -c /opt/msoa/kafka.properties > "$run/kafka-format.log"
spawn kafka /opt/kafka/bin/kafka-server-start.sh /opt/msoa/kafka.properties

mkdir -p /opt/keycloak/data/import
python - <<'PYTHON'
import json
from pathlib import Path
realm = json.loads(Path("/opt/msoa/realm.json").read_text())
for name in ("orders", "payments", "shipping"):
    client = next(c for c in realm["clients"] if c["clientId"] == f"msoa-{name}-internal")
    client["secret"] = Path(f"/var/lib/msoa/{name}-client-secret").read_text().strip()
Path("/opt/keycloak/data/import/msoa-realm.json").write_text(json.dumps(realm))
PYTHON
spawn keycloak env KC_DB=postgres KC_DB_URL=jdbc:postgresql://127.0.0.1:5432/keycloak_db \
    KC_DB_USERNAME=keycloak KC_DB_PASSWORD="$db_password" JAVA_OPTS_KC_HEAP='-Xms96m -Xmx384m' \
    /opt/keycloak/bin/kc.sh start-dev --http-port=8181 --hostname="${PUBLIC_ISSUER%/realms/msoa}" --import-realm

await kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:29092 --list
for topic in orders payments shipments inventory inventory-events auth catalog; do
    /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:29092 --create --if-not-exists --topic "$topic" > /dev/null
done
await rabbit tcp 5672
await mongo tcp 27017

certs=/srv/inventory/inventory-backend/certs
mkdir -p "$certs"
openssl req -x509 -newkey rsa:2048 -nodes -days 3 -subj /CN=MSOA-Lab \
    -keyout "$run/ca.key" -out "$certs/ca.crt" > "$run/certificates.log" 2>&1
for subject in server client; do
    openssl req -newkey rsa:2048 -nodes -subj "/CN=$subject" \
        -keyout "$certs/$subject.key" -out "$run/$subject.csr" >> "$run/certificates.log" 2>&1
    openssl x509 -req -days 3 -in "$run/$subject.csr" -CA "$certs/ca.crt" -CAkey "$run/ca.key" \
        -CAcreateserial -out "$certs/$subject.crt" -extfile <(printf 'subjectAltName=DNS:localhost,IP:127.0.0.1\n') \
        >> "$run/certificates.log" 2>&1
done
export JWT_ISSUER="${PUBLIC_ISSUER:-http://localhost:18181/realms/msoa}"
token_url=http://127.0.0.1:8181/realms/msoa/protocol/openid-connect/token
export JWT_JWKS=http://127.0.0.1:8181/realms/msoa/protocol/openid-connect/certs JWT_AUDIENCE=msoa-api
export KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:29092 SPRING_KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:29092
export JAVA_TOOL_OPTIONS='-Xms32m -Xmx240m -XX:ActiveProcessorCount=2'

inventory() {
    cd /srv/inventory/inventory-backend
    exec env PYTHONPATH=/opt/python/inventory DB_HOST=127.0.0.1 DB_PORT=5432 DB_USER=inventory \
        DB_PASSWORD="$db_password" KAFKA_SERVER=127.0.0.1:29092 INVENTORY_TLS_DIR="$certs" python start.py
}
payments() {
    cd /srv/payments
    exec env PYTHONPATH=/opt/python/payments DATABASE_URL="postgresql://payments:$db_password@127.0.0.1:5432/payments_db" \
        ORDERS_URL=http://127.0.0.1:8084 RABBITMQ_URL=amqp://guest:guest@127.0.0.1:5672/ \
        JWKS_URL="$JWT_JWKS" KAFKA_CONSUME_ORDER_CANCELLED=true REQUIRE_JWT=true \
        ORDERS_OAUTH_TOKEN_URL="$token_url" ORDERS_OAUTH_CLIENT_ID=msoa-payments-internal \
        ORDERS_OAUTH_CLIENT_SECRET="$payments_secret" \
        python -m uvicorn main:app --host 0.0.0.0 --port 8085
}
catalog() {
    cd /srv/catalog
    export MONGODB_URI=mongodb://127.0.0.1:27017/catalog_db JWT_JWKS_URI="$JWT_JWKS"
    node src/seed-if-empty.js
    exec node src/server.js
}
analytics() {
    cd /srv/analytics
    exec env DB_URL=jdbc:postgresql://127.0.0.1:5432/analytics_db DB_USER=analytics \
        DB_PASSWORD="$db_password" java -jar analytics-1.0.0.jar
}
spawn auth env SERVER_PORT=8081 SPRING_PROFILES_ACTIVE=keycloak DB_URL=jdbc:postgresql://127.0.0.1:5432/auth_db \
    DB_USER=auth DB_PASSWORD="$db_password" KEYCLOAK_ISSUER_URI="$JWT_ISSUER" KEYCLOAK_JWK_SET_URI="$JWT_JWKS" \
    java -jar /srv/auth.jar
spawn catalog catalog
spawn inventory inventory
spawn orders env DB_URL=jdbc:postgresql://127.0.0.1:5432/orders_db DB_USER=orders DB_PASSWORD="$db_password" \
    INVENTORY_STOCK_IDEMPOTENT=true SERVICES_OAUTH_TOKEN_URL="$token_url" SERVICES_OAUTH_CLIENT_ID=msoa-orders-internal \
    SERVICES_OAUTH_CLIENT_SECRET="$orders_secret" INVENTORY_GRPC_TARGET=localhost:50051 INVENTORY_GRPC_CA="$certs/ca.crt" \
    INVENTORY_GRPC_CERT="$certs/client.crt" INVENTORY_GRPC_KEY="$certs/client.key" java -jar /app/orders.jar
spawn gateway java -jar /app/gateway.jar
spawn payments payments
spawn shipping env SPRING_PROFILES_ACTIVE=lab DB_URL=jdbc:postgresql://127.0.0.1:5432/shipping_db \
    DB_USER=shipping DB_PASSWORD="$db_password" ORDERS_URL=http://127.0.0.1:8084 \
    SHIPPING_SECURITY_MODE=jwt SHIPPING_SECURITY_ISSUER="$JWT_ISSUER" SHIPPING_SECURITY_JWKS="$JWT_JWKS" \
    SHIPPING_ORDERS_OAUTH_TOKEN_URL="$token_url" SHIPPING_ORDERS_OAUTH_CLIENT_ID=msoa-shipping-internal \
    SHIPPING_ORDERS_OAUTH_CLIENT_SECRET="$shipping_secret" SHIPPING_SECURITY_AUDIENCE=msoa-api SPRING_RABBITMQ_HOST=127.0.0.1 \
    SPRING_RABBITMQ_USERNAME=guest SPRING_RABBITMQ_PASSWORD=guest java -jar /srv/shipping.jar
spawn analytics analytics
spawn frontend nginx -c /opt/msoa/nginx.conf -g 'daemon off;'
echo 'MSOA lab started. Service logs are in /run/msoa.'
while sleep 15; do :; done
