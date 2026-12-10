import db from "../config/database.js";

const SELECT_FIELDS = `
  SELECT id, name, category, price, image, description
  FROM products
`;

const Product = {
  findAll() {
    return db.prepare(`${SELECT_FIELDS} ORDER BY id ASC`).all();
  },

  findById(id) {
    return (
      db.prepare(`${SELECT_FIELDS} WHERE id = ?`).get(id) ?? null
    );
  }
};

export default Product;
