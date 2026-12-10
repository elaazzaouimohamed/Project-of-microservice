import db from "./config/database.js";
import products from "./data/products.js";

const insertProduct = db.prepare(`
  INSERT OR IGNORE INTO products (id, name, category, price, image, description)
  VALUES (?, ?, ?, ?, ?, ?)
`);

try {
  const { count } = db.prepare("SELECT COUNT(*) AS count FROM products").get();

  if (count === 0) {
    db.exec("BEGIN IMMEDIATE");
    for (const product of products) {
      insertProduct.run(
        product.id,
        product.name,
        product.category,
        product.price,
        product.image,
        product.description
      );
    }
    db.exec("COMMIT");
    console.log(`Catalog initialized with ${products.length} products.`);
  } else {
    console.log(`Catalog database already contains ${count} products; seed skipped.`);
  }
} catch (error) {
  try {
    db.exec("ROLLBACK");
  } catch {
    // Ignore rollback errors when no transaction is active.
  }
  console.error("Catalog initialization failed:", error);
  process.exitCode = 1;
} finally {
  db.close();
}
