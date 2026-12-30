db.getSiblingDB("catalog_db").createUser({
  user: "catalog",
  pwd: process.env.CATALOG_DB_PASSWORD,
  roles: [{ role: "readWrite", db: "catalog_db" }]
});
