import express from "express";
import cors from "cors";

import productRoutes from "./routes/productRoutes.js";

export function createApp({ port, frontendOrigin }) {
  const app = express();

  app.use(cors({ origin: frontendOrigin }));
  app.use(express.json());

  app.get("/", (req, res) => {
    res.status(200).json({ service: "catalog", status: "running", port });
  });

  // Contract endpoints: Catalog intentionally has no /api prefix.
  app.use("/products", productRoutes);

  app.use((req, res) => {
    res.status(404).json({
      message: `Route not found: ${req.method} ${req.originalUrl}`,
      status: 404
    });
  });

  app.use((error, req, res, next) => {
    if (res.headersSent) return next(error);

    if (error.type === "entity.parse.failed") {
      return res.status(400).json({
        message: "Invalid JSON body.",
        status: 400
      });
    }

    console.error("Unhandled Catalog error:", error);
    return res.status(500).json({
      message: "Internal server error.",
      status: 500
    });
  });

  return app;
}
