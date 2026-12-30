import { getProductsCollection } from "../config/database.js";

// Keep the public response aligned with API Contract v16.
// MongoDB's internal _id and future internal fields are not exposed.
const PRODUCT_PROJECTION = {
  _id: 0,
  id: 1,
  name: 1,
  category: 1,
  price: 1,
  image: 1,
  description: 1
};

const Product = {
  async findAll() {
    return getProductsCollection()
      .find({}, { projection: PRODUCT_PROJECTION })
      .sort({ id: 1 })
      .toArray();
  },

  async findById(id) {
    return getProductsCollection().findOne(
      { id },
      { projection: PRODUCT_PROJECTION }
    );
  },

  async findBySupplier(supplierId) {
    return getProductsCollection()
      .find({ supplierId }, { projection: PRODUCT_PROJECTION })
      .sort({ id: 1 })
      .toArray();
  },

  // Next integer id; the unique index on "id" settles concurrent inserts.
  async create(fields) {
    const products = getProductsCollection();
    for (let attempt = 0; attempt < 5; attempt++) {
      const [last] = await products.find().sort({ id: -1 }).limit(1).toArray();
      const id = (last?.id ?? 0) + 1;
      try {
        await products.insertOne({ id, ...fields });
        return Product.findById(id);
      } catch (error) {
        if (error.code !== 11000) throw error;
      }
    }
    throw new Error("Could not allocate a product id.");
  },

  // With supplierId, the ownership check and the write are one atomic operation.
  async update(id, changes, supplierId) {
    const filter = supplierId ? { id, supplierId } : { id };
    return getProductsCollection().findOneAndUpdate(
      filter,
      { $set: changes },
      { returnDocument: "after", projection: PRODUCT_PROJECTION }
    );
  }
};

export default Product;
