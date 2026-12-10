import db, { closeDB } from "./config/database.js";

try {
  const rows = db.prepare(`
    SELECT id, name, category, price
    FROM products
    ORDER BY id
  `).all();

  console.log(`SQLite connection OK. Product count: ${rows.length}`);
  console.table(rows);
} catch (error) {
  console.error("Database test failed:", error);
  process.exitCode = 1;
} finally {
  closeDB();
}
