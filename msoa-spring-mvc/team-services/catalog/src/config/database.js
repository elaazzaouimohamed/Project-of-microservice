import { MongoClient } from "mongodb";
import dotenv from "dotenv";
import { fileURLToPath } from "node:url";

// Load the local MongoDB credentials file when running directly on Fedora.
// In Docker/Kubernetes, environment variables or MONGODB_URI can be injected.
const mongoEnvPath = fileURLToPath(new URL("../../.env.mongo", import.meta.url));
dotenv.config({ path: mongoEnvPath, override: false, quiet: true });

const databaseName = process.env.MONGODB_DATABASE ?? "catalog_db";
const mongoHost = process.env.MONGODB_HOST ?? "127.0.0.1";
const mongoPort = process.env.MONGODB_PORT ?? "27017";

function buildMongoUri() {
  if (process.env.MONGODB_URI) {
    return process.env.MONGODB_URI;
  }

  const username = process.env.MONGO_CATALOG_USERNAME;
  const password = process.env.MONGO_CATALOG_PASSWORD;

  if (!username || !password) {
    throw new Error(
      "MongoDB credentials are missing. Set MONGODB_URI or " +
      "MONGO_CATALOG_USERNAME and MONGO_CATALOG_PASSWORD."
    );
  }

  const safeUsername = encodeURIComponent(username);
  const safePassword = encodeURIComponent(password);
  const safeDatabase = encodeURIComponent(databaseName);

  return (
    `mongodb://${safeUsername}:${safePassword}@${mongoHost}:${mongoPort}/` +
    `${safeDatabase}?authSource=${safeDatabase}`
  );
}

const client = new MongoClient(buildMongoUri(), {
  serverSelectionTimeoutMS: 10000,
  maxPoolSize: Number(process.env.MONGODB_MAX_POOL_SIZE ?? 20)
});

let database = null;
let productsCollection = null;

export async function connectDB() {
  if (database) return database;

  await client.connect();
  database = client.db(databaseName);
  productsCollection = database.collection("products");

  // Product IDs are part of the existing API contract and must remain unique.
  await productsCollection.createIndex({ id: 1 }, { unique: true });

  console.log(`MongoDB connected: ${databaseName}`);
  return database;
}

export function getProductsCollection() {
  if (!productsCollection) {
    throw new Error("MongoDB is not connected. Call connectDB() first.");
  }

  return productsCollection;
}

export async function closeDB() {
  if (!database) return;

  await client.close();
  database = null;
  productsCollection = null;
  console.log("MongoDB connection closed.");
}

export default client;
