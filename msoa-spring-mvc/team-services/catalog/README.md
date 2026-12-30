# Catalog MongoDB bootstrap (local Fedora/Docker)

This bundle starts one persistent MongoDB 8.0 instance for the Catalog service. It creates:

- database: `catalog_db`
- admin user: configured by `MONGO_ROOT_USERNAME` / `MONGO_ROOT_PASSWORD`
- application user: configured by `MONGO_CATALOG_USERNAME` / `MONGO_CATALOG_PASSWORD`, with only `readWrite` on `catalog_db`
- persistent Docker volume: `catalog_mongodb_data`

The old SQLite files are not deleted or modified. The Catalog application is not switched to MongoDB by this setup alone; that is the next migration step.

## 1. Copy the files

Copy `compose.mongodb.yaml`, `.env.mongo.example`, and the `mongo-init/` directory into the root of your `catalog-service` project (next to its existing `compose.yaml`).

## 2. Check available disk space first

```bash
df -h /
docker system df
```

Do not pull the MongoDB image if the root filesystem is nearly full. Free space safely first; do not delete Docker volumes that may contain project data.

## 3. Create local credentials

From the `catalog-service` directory:

```bash
cp .env.mongo.example .env.mongo
ROOT_PASS=$(openssl rand -hex 24)
APP_PASS=$(openssl rand -hex 24)
sed -i "s/REPLACE_WITH_LONG_RANDOM_HEX_PASSWORD/$ROOT_PASS/" .env.mongo
sed -i "s/REPLACE_WITH_ANOTHER_LONG_RANDOM_HEX_PASSWORD/$APP_PASS/" .env.mongo
chmod 600 .env.mongo
# Add the generated credentials file to Git exclusions (the current project ignores only .env).
grep -qxF '.env.mongo' .gitignore || printf '\n.env.mongo\n' >> .gitignore
```

Keep `.env.mongo` private. Do not commit it or paste its contents into chat.

## 4. Start MongoDB

```bash
docker compose -p catalog-service --env-file .env.mongo -f compose.mongodb.yaml up -d
```

Wait until it is healthy:

```bash
docker compose -p catalog-service --env-file .env.mongo -f compose.mongodb.yaml ps
```

## 5. Verify the application database user

```bash
set -a
source .env.mongo
set +a

docker exec catalog-mongodb mongosh --quiet \
  --username "$MONGO_CATALOG_USERNAME" \
  --password "$MONGO_CATALOG_PASSWORD" \
  --authenticationDatabase catalog_db \
  catalog_db \
  --eval "db.runCommand({ ping: 1 })"
```

Expected: `{ ok: 1 }` (formatting may vary). This confirms the least-privilege Catalog user can authenticate to its own database.

## 6. Connection string for the Catalog application

Use this locally when the Node process runs on Fedora:

```text
mongodb://catalog_app:<APP_PASSWORD>@127.0.0.1:27017/catalog_db?authSource=catalog_db
```

Replace `<APP_PASSWORD>` with the value in `.env.mongo`; do not paste the real URI into Git.

When the Catalog container is later attached to the same Compose network, use hostname `mongodb` instead of `127.0.0.1`:

```text
mongodb://catalog_app:<APP_PASSWORD>@mongodb:27017/catalog_db?authSource=catalog_db
```

For Kubernetes, the application must use a Kubernetes Service DNS name and credentials stored in a Secret; this local Compose URI is not the Kubernetes connection string.

## Important

- Do not run `docker compose down -v`; that deletes the persistent MongoDB volume.
- Mongo init scripts run only when `/data/db` is first initialized. If initial setup fails after creating the volume, inspect logs before deciding how to recover.
- This only provisions MongoDB. It does not migrate SQLite data or change `database.js`, models, controllers, Docker images, or Kubernetes manifests.
