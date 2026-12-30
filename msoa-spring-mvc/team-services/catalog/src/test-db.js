import { connectDB, getProductsCollection, closeDB } from "./config/database.js";

try {
  await connectDB();

  const rows = await getProductsCollection()
    .find(
      {},
      {
        projection: {
          _id: 0,
          id: 1,
          name: 1,
          category: 1,
          price: 1
        }
      }
    )
    .sort({ id: 1 })
    .toArray();

  console.log(`MongoDB connection OK. Product count: ${rows.length}`);
  console.table(rows);
} catch (error) {
  console.error("Database test failed:", error);
  process.exitCode = 1;
} finally {
  await closeDB().catch(error => {
    console.error("MongoDB close failed:", error);
    process.exitCode = 1;
  });
}
