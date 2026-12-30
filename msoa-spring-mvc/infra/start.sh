#!/usr/bin/env bash
set -euo pipefail

if [[ ${1:-} == health ]]; then
    for port in "${GATEWAY_PORT:-8080}" "${ORDERS_PORT:-8084}"; do
        exec 3<>"/dev/tcp/127.0.0.1/$port"
        printf 'GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
        read -r protocol status rest <&3
        [[ $status == 200 ]]
        exec 3>&-
    done
    exit 0
fi

java -jar /app/orders.jar &
orders_pid=$!
java -jar /app/gateway.jar &
gateway_pid=$!

stop() {
    kill -TERM "$orders_pid" "$gateway_pid" 2>/dev/null || true
    wait "$orders_pid" "$gateway_pid" 2>/dev/null || true
}
trap 'stop; exit 0' TERM INT
set +e
wait -n "$orders_pid" "$gateway_pid"
code=$?
stop
exit "$code"
