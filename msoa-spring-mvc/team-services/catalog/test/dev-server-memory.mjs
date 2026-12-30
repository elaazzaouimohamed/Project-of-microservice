// Test only: real HTTP/JWT/mTLS code, with an in-memory array instead of MongoDB.
import Product from "../src/models/Product.js";
import seed from "../src/data/products.js";
import { createApp } from "../src/app.js";
import { startMtlsServer } from "../src/mtls.js";

const rows = seed.map(p => ({ ...p }));
const view = p => { if (!p) return null; const { supplierId, ...rest } = p; return { ...rest }; };
Object.assign(Product, {
  findAll: async () => rows.map(view),
  findById: async id => view(rows.find(p => p.id === id)),
  findBySupplier: async s => rows.filter(p => p.supplierId === s).map(view),
  create: async fields => { const p = { id: rows.length + 1, ...fields }; rows.push(p); return view(p); },
  update: async (id, changes, s) => {
    const p = rows.find(x => x.id === id && (!s || x.supplierId === s));
    return p ? view(Object.assign(p, changes)) : null;
  }
});

createApp({ port: 8082, frontendOrigin: "http://localhost:5173" }).listen(8082, "127.0.0.1");
if (process.env.MTLS_ENABLED === "true") startMtlsServer("127.0.0.1");
