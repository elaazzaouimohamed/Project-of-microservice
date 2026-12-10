import db from "./config/database.js";
import products from "./data/products.js";

const upsertProduct = db.prepare(`
  INSERT INTO products (id, name, category, price, image, description)
  VALUES (?, ?, ?, ?, ?, ?)
  ON CONFLICT(id) DO UPDATE SET
    name = excluded.name,
    category = excluded.category,
    price = excluded.price,
    image = excluded.image,
    description = excluded.description
`);

try {
  db.exec("BEGIN IMMEDIATE");
  for (const product of products) {
    upsertProduct.run(
      product.id,
      product.name,
      product.category,
      product.price,
      product.image,
      product.description
    );
  }
  db.exec("COMMIT");
  console.log(`Catalog seed completed: ${products.length} products inserted/updated.`);
} catch (error) {
  try {
    db.exec("ROLLBACK");
  } catch {
    // Ignore rollback errors when no transaction is active.
  }
  console.error("Catalog seed failed:", error);
  process.exitCode = 1;
} finally {
  db.close();
}
