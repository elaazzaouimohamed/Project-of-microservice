import { DatabaseSync } from "node:sqlite";
import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";

// Store the Catalog database inside catalog-service/data/catalog.db.
// This path is independent from the terminal's current working directory.
const databasePath = fileURLToPath(
  new URL("../../data/catalog.db", import.meta.url)
);

mkdirSync(dirname(databasePath), { recursive: true });

const db = new DatabaseSync(databasePath);

db.exec(`
  PRAGMA foreign_keys = ON;

  CREATE TABLE IF NOT EXISTS products (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    category TEXT NOT NULL,
    price REAL NOT NULL CHECK (price >= 0),
    image TEXT NOT NULL DEFAULT '',
    description TEXT NOT NULL DEFAULT ''
  );
`);

export function connectDB() {
  db.prepare("SELECT 1").get();
  console.log(`SQLite connected: ${databasePath}`);
}

export function closeDB() {
  db.close();
}

export default db;
