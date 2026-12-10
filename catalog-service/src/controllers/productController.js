import Product from "../models/Product.js";

function sendError(res, status, message) {
  return res.status(status).json({ message, status });
}

// GET /products
export function getAllProducts(req, res) {
  try {
    const products = Product.findAll();
    return res.status(200).json(products);
  } catch (error) {
    console.error("Error fetching products:", error);
    return sendError(res, 500, "Internal server error.");
  }
}

// GET /products/:id
export function getProductById(req, res) {
  const rawId = req.params.id;

  // The API contract defines product IDs as integers.
  if (!/^-?\d+$/.test(rawId) || !Number.isSafeInteger(Number(rawId))) {
    return sendError(res, 400, "Product id must be an integer.");
  }

  try {
    const product = Product.findById(Number(rawId));

    if (!product) {
      return sendError(res, 404, `Product not found: ${rawId}`);
    }

    return res.status(200).json(product);
  } catch (error) {
    console.error("Error fetching product:", error);
    return sendError(res, 500, "Internal server error.");
  }
}
