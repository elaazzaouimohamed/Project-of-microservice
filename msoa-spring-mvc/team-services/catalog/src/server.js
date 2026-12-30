import "dotenv/config";

import { connectDB, closeDB } from "./config/database.js";
import { createApp } from "./app.js";
import { startMtlsServer } from "./mtls.js";

const PORT = Number.parseInt(process.env.PORT ?? "8082", 10);
const HOST = process.env.HOST ?? "0.0.0.0";
const FRONTEND_ORIGIN = process.env.FRONTEND_ORIGIN ?? "http://localhost:5173";

if (!Number.isInteger(PORT) || PORT < 1 || PORT > 65535) {
  throw new Error(`Invalid PORT value: ${process.env.PORT}`);
}

const app = createApp({ port: PORT, frontendOrigin: FRONTEND_ORIGIN });

let server;
let mtlsServer;
let shuttingDown = false;

async function shutdown(signal) {
  if (shuttingDown) return;
  shuttingDown = true;
  console.log(`${signal} received. Shutting down Catalog...`);

  try {
    mtlsServer?.close();
    if (server) {
      await new Promise((resolve, reject) => {
        server.close(error => error ? reject(error) : resolve());
      });
    }
  } catch (error) {
    console.error("HTTP server shutdown error:", error);
  }

  try {
    await closeDB();
    process.exitCode = 0;
  } catch (error) {
    console.error("MongoDB shutdown error:", error);
    process.exitCode = 1;
  }
}

try {
  // Do not accept HTTP requests until MongoDB and its required index are ready.
  await connectDB();

  server = app.listen(PORT, HOST, () => {
    console.log(`Catalog Service listening on http://${HOST}:${PORT}`);
    console.log("Public: GET /products, GET /products/:id");
    console.log("Protected: GET /products/mine, POST /products, PATCH /products/:id");
  });

  server.on("error", async error => {
    console.error("Catalog HTTP server failed:", error);
    await closeDB().catch(closeError => {
      console.error("MongoDB close failed:", closeError);
    });
    process.exit(1);
  });

  if (process.env.MTLS_ENABLED === "true") mtlsServer = startMtlsServer(HOST);

  process.once("SIGTERM", () => void shutdown("SIGTERM"));
  process.once("SIGINT", () => void shutdown("SIGINT"));
} catch (error) {
  console.error("Catalog startup failed:", error);
  await closeDB().catch(() => {});
  process.exit(1);
}
