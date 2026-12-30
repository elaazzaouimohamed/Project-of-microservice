import Product from "../models/Product.js";

function sendError(res, status, message) {
  return res.status(status).json({ message, status });
}

// GET /products
export async function getAllProducts(req, res) {
  try {
    const products = await Product.findAll();
    return res.status(200).json(products);
  } catch (error) {
    console.error("Error fetching products:", error);
    return sendError(res, 500, "Internal server error.");
  }
}

// GET /products/:id
export async function getProductById(req, res) {
  const rawId = req.params.id;

  // The API contract defines product IDs as integers.
  if (!/^\d+$/.test(rawId) || !Number.isSafeInteger(Number(rawId))) {
    return sendError(res, 400, "Product id must be an integer.");
  }

  try {
    const product = await Product.findById(Number(rawId));

    if (!product) {
      return sendError(res, 404, `Product not found: ${rawId}`);
    }

    return res.status(200).json(product);
  } catch (error) {
    console.error("Error fetching product:", error);
    return sendError(res, 500, "Internal server error.");
  }
}

const TEXT_FIELDS = ["name", "category", "image", "description"];
const FIELDS = [...TEXT_FIELDS, "price"];

// Allow-list: clients can never set id, supplierId or other internal fields.
function validate(body, { partial }) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return "A JSON object is required.";
  }
  const keys = Object.keys(body);
  const unknown = keys.filter(key => !FIELDS.includes(key));
  if (unknown.length) return `Unknown field(s): ${unknown.join(", ")}`;
  if (partial && keys.length === 0) return "Nothing to update.";

  for (const key of partial ? keys : FIELDS) {
    const value = body[key];
    if (TEXT_FIELDS.includes(key) && (typeof value !== "string" || !value.trim())) {
      return `${key} must be a non-empty string.`;
    }
    if (key === "price" && !(Number.isFinite(value) && value > 0)) {
      return "price must be a positive number.";
    }
  }
  return null;
}

// GET /products/mine
export async function getMyProducts(req, res) {
  try {
    return res.status(200).json(await Product.findBySupplier(req.user.sub));
  } catch (error) {
    console.error("Error fetching supplier products:", error);
    return sendError(res, 500, "Internal server error.");
  }
}

// POST /products
export async function createProduct(req, res) {
  const problem = validate(req.body, { partial: false });
  if (problem) return sendError(res, 400, problem);

  // The owner comes from the verified token, never from the request body.
  const owner = req.user.roles.includes("ADMIN") ? {} : { supplierId: req.user.sub };

  try {
    const product = await Product.create({ ...req.body, ...owner });
    return res.status(201).json(product);
  } catch (error) {
    console.error("Error creating product:", error);
    return sendError(res, 500, "Internal server error.");
  }
}

// PATCH /products/:id
export async function updateProduct(req, res) {
  const rawId = req.params.id;
  if (!/^\d+$/.test(rawId) || !Number.isSafeInteger(Number(rawId))) {
    return sendError(res, 400, "Product id must be an integer.");
  }
  const problem = validate(req.body, { partial: true });
  if (problem) return sendError(res, 400, problem);

  const id = Number(rawId);
  const supplierId = req.user.roles.includes("ADMIN") ? undefined : req.user.sub;

  try {
    const updated = await Product.update(id, req.body, supplierId);
    if (updated) return res.status(200).json(updated);

    if (supplierId && (await Product.findById(id))) {
      return sendError(res, 403, "You can only modify your own products.");
    }
    return sendError(res, 404, `Product not found: ${rawId}`);
  } catch (error) {
    console.error("Error updating product:", error);
    return sendError(res, 500, "Internal server error.");
  }
}
