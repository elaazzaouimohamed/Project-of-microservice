import express from "express";
import {
  getAllProducts,
  getMyProducts,
  getProductById,
  createProduct,
  updateProduct
} from "../controllers/productController.js";
import { authenticate, adminOrSupplier } from "../middleware/auth.js";

const router = express.Router();
const canRead = [authenticate, adminOrSupplier("products.read")];
const canWrite = [authenticate, adminOrSupplier("products.write")];

// Public
router.get("/", getAllProducts);
router.get("/mine", canRead, getMyProducts); // must stay before "/:id"
router.get("/:id", getProductById);

// Protected
router.post("/", canWrite, createProduct);
router.patch("/:id", canWrite, updateProduct);

export default router;
