import https from "node:https";
import { readFileSync } from "node:fs";
import express from "express";
import { getAllProducts, getProductById } from "./controllers/productController.js";

// Internal listener: encrypted, client certificate mandatory, read-only routes.
export function startMtlsServer(host, env = process.env) {
  const port = Number(env.MTLS_PORT ?? 8443);
  const dir = env.MTLS_CERT_DIR ?? "/etc/catalog/tls";
  const allowed = (env.MTLS_ALLOWED_CLIENTS ?? "orders").split(",");

  const app = express();
  app.use((req, res, next) => {
    const name = req.socket.getPeerCertificate()?.subject?.CN;
    if (allowed.includes(name)) return next();
    return res.status(403).json({ message: `Service not allowed: ${name}`, status: 403 });
  });
  app.get("/products", getAllProducts);
  app.get("/products/:id", getProductById);

  const server = https.createServer(
    {
      key: readFileSync(`${dir}/tls.key`),
      cert: readFileSync(`${dir}/tls.crt`),
      ca: readFileSync(`${dir}/ca.crt`),
      requestCert: true,
      rejectUnauthorized: true, // no or untrusted certificate: handshake fails
      minVersion: "TLSv1.2"
    },
    app
  );
  return server.listen(port, host, () => console.log(`Catalog mTLS listening on ${port}`));
}
