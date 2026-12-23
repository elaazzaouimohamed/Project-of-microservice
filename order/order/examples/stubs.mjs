// Fake Catalog (8082), Inventory (8083) and Shipping (8086) so the Orders service can be tried alone.
// Data comes from src/data/products.js of the MSOA-E-com-Demo frontend.
// Run: node examples/stubs.mjs
import http from "node:http";

const products = {
  1: { id: 1, name: "Lenovo ThinkPad E14", category: "Laptops", price: 8499 },
  2: { id: 2, name: "Samsung Galaxy A55", category: "Smartphones", price: 4299 },
  3: { id: 3, name: "Sony WH-1000XM5", category: "Audio", price: 3499 },
  4: { id: 4, name: "Logitech MX Master 3S", category: "Accessories", price: 1199 },
  5: { id: 5, name: "Dell UltraSharp 27", category: "Monitors", price: 3999 },
  6: { id: 6, name: "Apple iPad Air", category: "Tablets", price: 7299 },
};
const stock = { 1: 12, 2: 20, 3: 8, 4: 25, 5: 10, 6: 15 };
// orderId -> shipment status; change it with: POST /__shipment/{orderId}/{STATUS} on port 8086
const shipments = {};

const send = (res, code, body) => {
  res.writeHead(code, { "Content-Type": "application/json" });
  res.end(JSON.stringify(body));
};
const readJson = (req) =>
  new Promise((resolve) => {
    let data = "";
    req.on("data", (c) => (data += c));
    req.on("end", () => resolve(data ? JSON.parse(data) : {}));
  });

http.createServer((req, res) => {
  const m = req.url.match(/^\/products\/(\d+)$/);
  if (req.method === "GET" && m) {
    const p = products[m[1]];
    return p ? send(res, 200, p) : send(res, 404, { message: "Product not found" });
  }
  if (req.method === "GET" && req.url === "/products") return send(res, 200, Object.values(products));
  send(res, 404, { message: "Not found" });
}).listen(8082, () => console.log("Catalog   stub on :8082"));

http.createServer(async (req, res) => {
  const m = req.url.match(/^\/api\/inventory\/(\d+)$/);
  if (req.method === "GET" && m) return send(res, 200, { productId: +m[1], stock: stock[m[1]] ?? 0 });
  if (req.method === "POST" && ["/api/inventory/reserve", "/api/inventory/release"].includes(req.url)) {
    const { items = [] } = await readJson(req);
    if (req.url.endsWith("reserve")) {
      // atomic: check everything first, then modify
      if (!items.every((i) => (stock[i.productId] ?? 0) >= i.quantity))
        return send(res, 409, { message: "Insufficient stock" });
      items.forEach((i) => (stock[i.productId] -= i.quantity));
    } else {
      items.forEach((i) => (stock[i.productId] += i.quantity));
    }
    return send(res, 200, { success: true });
  }
  send(res, 404, { message: "Not found" });
}).listen(8083, () => console.log("Inventory stub on :8083"));

http.createServer((req, res) => {
  let m = req.url.match(/^\/api\/shipments\/order\/(.+)$/);
  if (req.method === "GET" && m) {
    const status = shipments[m[1]];
    return status ? send(res, 200, { id: "ship-" + m[1], orderId: m[1], status }) : send(res, 404, { message: "No shipment" });
  }
  m = req.url.match(/^\/api\/shipments\/ship-(.+)\/status$/);
  if (req.method === "PATCH" && m) {
    let data = "";
    req.on("data", (c) => (data += c));
    req.on("end", () => {
      shipments[m[1]] = JSON.parse(data).status;
      send(res, 200, { id: "ship-" + m[1], orderId: m[1], status: shipments[m[1]] });
    });
    return;
  }
  m = req.url.match(/^\/__shipment\/(.+)\/([A-Z_]+)$/);
  if (req.method === "POST" && m) {
    shipments[m[1]] = m[2];
    return send(res, 200, { orderId: m[1], status: m[2] });
  }
  send(res, 404, { message: "Not found" });
}).listen(8086, () => console.log("Shipping  stub on :8086"));
