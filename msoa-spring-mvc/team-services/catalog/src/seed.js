import { connectDB, getProductsCollection, closeDB } from "./config/database.js";
import products from "./data/products.js";

try {
  await connectDB();

  const collection = getProductsCollection();
  const operations = products.map(product => ({
    updateOne: {
      filter: { id: product.id },
      update: { $set: product },
      upsert: true
    }
  }));

  const result = await collection.bulkWrite(operations, { ordered: true });

  console.log("Catalog seed completed.");
  console.log({
    inserted: result.upsertedCount,
    updated: result.modifiedCount,
    matched: result.matchedCount
  });
} catch (error) {
  console.error("Catalog seed failed:", error);
  process.exitCode = 1;
} finally {
  await closeDB().catch(error => {
    console.error("MongoDB close failed:", error);
    process.exitCode = 1;
  });
}
