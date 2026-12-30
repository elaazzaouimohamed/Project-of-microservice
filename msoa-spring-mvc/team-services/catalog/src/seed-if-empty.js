import { connectDB, getProductsCollection, closeDB } from "./config/database.js";
import products from "./data/products.js";

try {
  await connectDB();

  const collection = getProductsCollection();
  if ((await collection.countDocuments()) === 0) {
    // Upsert: several replicas may seed an empty database at the same time.
    const result = await collection.bulkWrite(
      products.map(product => ({
        updateOne: { filter: { id: product.id }, update: { $setOnInsert: product }, upsert: true }
      })),
      { ordered: false }
    );
    console.log(`Catalog initialized with ${result.upsertedCount} products.`);
  } else {
    console.log("Catalog already initialized; seed skipped.");
  }
} catch (error) {
  console.error("Catalog initialization failed:", error);
  process.exitCode = 1;
} finally {
  await closeDB().catch(error => {
    console.error("MongoDB close failed:", error);
    process.exitCode = 1;
  });
}
