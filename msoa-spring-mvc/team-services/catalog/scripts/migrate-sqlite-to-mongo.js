import { DatabaseSync } from "node:sqlite";
import { MongoClient } from "mongodb";
import dotenv from "dotenv";
import path from "node:path";
import { fileURLToPath } from "node:url";

const projectRoot = fileURLToPath(new URL("../", import.meta.url));

dotenv.config({
  path: path.join(projectRoot, ".env.mongo")
});

const requiredEnv = [
  "MONGO_CATALOG_USERNAME",
  "MONGO_CATALOG_PASSWORD"
];

for (const key of requiredEnv) {
  if (!process.env[key]) {
    throw new Error(`Missing environment variable: ${key}`);
  }
}

const sqlitePath = path.join(
  projectRoot,
  "data",
  "catalog.db"
);

const client = new MongoClient("mongodb://127.0.0.1:27017", {
  auth: {
    username: process.env.MONGO_CATALOG_USERNAME,
    password: process.env.MONGO_CATALOG_PASSWORD
  },
  authSource: "catalog_db",
  serverSelectionTimeoutMS: 10000
});

const fields = [
  "id",
  "name",
  "category",
  "price",
  "image",
  "description"
];

async function migrate() {
  let sqlite;
  let products;

  try {
    console.log("===== STEP 1: Reading SQLite =====");
    console.log(`Source: ${sqlitePath}`);

    sqlite = new DatabaseSync(sqlitePath);

    products = sqlite.prepare(`
      SELECT id, name, category, price, image, description
      FROM products
      ORDER BY id ASC
    `).all();

    sqlite.close();
    sqlite = null;

    if (products.length === 0) {
      throw new Error("SQLite contains no products.");
    }

    const ids = products.map(product => product.id);

    if (
      ids.some(id => !Number.isSafeInteger(id)) ||
      new Set(ids).size !== ids.length
    ) {
      throw new Error("Invalid or duplicate product IDs.");
    }

    for (const product of products) {
      if (
        !product.name ||
        !product.category ||
        !Number.isFinite(product.price) ||
        product.price < 0
      ) {
        throw new Error(`Invalid product data: ID ${product.id}`);
      }
    }

    console.log(`Read ${products.length} products from SQLite.`);

    console.log("\n===== STEP 2: Connecting to MongoDB =====");

    await client.connect();

    const database = client.db("catalog_db");
    const collection = database.collection("products");

    console.log("MongoDB connection successful.");

    console.log("\n===== STEP 3: Creating unique index =====");

    await collection.createIndex(
      { id: 1 },
      { unique: true }
    );

    console.log("Unique product ID index ready.");

    console.log("\n===== STEP 4: Migrating products =====");

    const operations = products.map(product => ({
      updateOne: {
        filter: { id: product.id },
        update: { $set: product },
        upsert: true
      }
    }));

    const result = await collection.bulkWrite(
      operations,
      { ordered: true }
    );

    console.log("Migration operations completed.");
    console.log({
      inserted: result.upsertedCount,
      updated: result.modifiedCount,
      matched: result.matchedCount
    });

    console.log("\n===== STEP 5: Verifying migrated data =====");

    const migrated = await collection
      .find(
        { id: { $in: ids } },
        { projection: { _id: 0 } }
      )
      .sort({ id: 1 })
      .toArray();

    if (migrated.length !== products.length) {
      throw new Error(
        `Expected ${products.length} products, found ${migrated.length}.`
      );
    }

    const sourceById = new Map(
      products.map(product => [product.id, product])
    );

    for (const actual of migrated) {
      const expected = sourceById.get(actual.id);

      for (const field of fields) {
        if (actual[field] !== expected[field]) {
          throw new Error(
            `Mismatch for product ${actual.id}, field: ${field}`
          );
        }
      }
    }

    const total = await collection.countDocuments();

    console.log("Verified products:");
    console.table(migrated);

    console.log(`\nSQLite products: ${products.length}`);
    console.log(`MongoDB products: ${total}`);

    if (total !== products.length) {
      console.warn(
        "Warning: MongoDB contains additional documents. They were not deleted."
      );
    }

    console.log("\nSUCCESS: All source products verified.");
  } finally {
    if (sqlite) sqlite.close();
    await client.close();
  }
}

migrate().catch(error => {
  console.error("\nMIGRATION FAILED:", error.message);
  process.exitCode = 1;
});
