#!/bin/bash
set -euo pipefail
for service in auth inventory orders payments shipping dashboard keycloak; do
    key="${service^^}_DB_PASSWORD"
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
        -v role="$service" -v database="${service}_db" -v password="${!key}" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
CREATE DATABASE :"database" OWNER :"role";
REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
SQL
done
psql -v ON_ERROR_STOP=1 -U orders -d orders_db -f /bootstrap/orders.sql
psql -v ON_ERROR_STOP=1 -U inventory -d inventory_db -f /bootstrap/inventory.sql
