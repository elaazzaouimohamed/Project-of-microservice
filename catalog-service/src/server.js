import "dotenv/config";
import express from "express";
import cors from "cors";

import { connectDB, closeDB } from "./config/database.js";
import productRoutes from "./routes/productRoutes.js";

const app = express();
const PORT = Number.parseInt(process.env.PORT ?? "8082", 10);
const HOST = process.env.HOST ?? "0.0.0.0";
const FRONTEND_ORIGIN = process.env.FRONTEND_ORIGIN ?? "http://localhost:5173";

if (!Number.isInteger(PORT) || PORT < 1 || PORT > 65535) {
  throw new Error(`Invalid PORT value: ${process.env.PORT}`);
}

app.use(cors({ origin: FRONTEND_ORIGIN }));
app.use(express.json());

app.get("/", (req, res) => {
  res.status(200).json({
    service: "catalog",
    status: "running",
    port: PORT
  });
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

try {
  connectDB();
  const server = app.listen(PORT, HOST, () => {
    console.log(`Catalog Service listening on http://${HOST}:${PORT}`);
    console.log("Endpoints: GET /products, GET /products/:id");
  });

  server.on("error", (error) => {
    console.error("Catalog HTTP server failed:", error);
    closeDB();
    process.exit(1);
  });

  const shutdown = (signal) => {
    console.log(`${signal} received. Shutting down Catalog...`);
    server.close(() => {
      closeDB();
      process.exit(0);
    });
  };

  process.once("SIGTERM", () => shutdown("SIGTERM"));
  process.once("SIGINT", () => shutdown("SIGINT"));
} catch (error) {
  console.error("Catalog startup failed:", error);
  try {
    closeDB();
  } catch {
    // Database may not have opened successfully.
  }
  process.exit(1);
}
