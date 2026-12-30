// Q7 + Q12. Needs Keycloak (after setup.mjs) and a running Catalog.
// Usage: node test/security-test.mjs [http://localhost:8082]
import { getToken } from "../keycloak/get-token.mjs";

const API = process.argv[2] ?? "http://localhost:8082";
const PRODUCT = { name: "Test keyboard", category: "Accessories", price: 500,
  image: "https://placehold.co/600x400", description: "Created by the security test." };
let failures = 0;

async function check(label, expected, method, path, token, body) {
  const res = await fetch(API + path, {
    method,
    headers: { "content-type": "application/json", ...(token && { authorization: `Bearer ${token}` }) },
    body: body && JSON.stringify(body)
  });
  const data = await res.json();
  const ok = res.status === expected;
  if (!ok) failures++;
  console.log(`${ok ? "PASS" : "FAIL"}  expected ${expected}  got ${res.status}  ${label}`);
  return data;
}

const WRITE = "openid products.read products.write";
const admin = await getToken("admin1", "msoa-frontend");
const customer = await getToken("customer1", "msoa-frontend");
const supplierA = await getToken("supplier-a", "supplier-portal", WRITE);
const supplierB = await getToken("supplier-b", "supplier-portal", WRITE);
const readOnly = await getToken("supplier-a", "supplier-portal", "openid products.read");
const expired = await getToken("admin1", "expiry-test");
await new Promise(resolve => setTimeout(resolve, 3000));

const before = await check("public read", 200, "GET", "/products/1");

await check("7a no token", 401, "PATCH", "/products/1", null, { price: 1 });
await check("7b invalid signature", 401, "PATCH", "/products/1", admin.slice(0, -20) + "A".repeat(20), { price: 1 });
await check("7b expired token", 401, "PATCH", "/products/1", expired, { price: 1 });
await check("7c customer changes a price", 403, "PATCH", "/products/1", customer, { price: 1 });
await check("7d admin changes a price", 200, "PATCH", "/products/1", admin, { price: before.price });

const mine = await check("12 supplier A creates a product", 201, "POST", "/products", supplierA, PRODUCT);
await check("12 supplier A updates own product", 200, "PATCH", `/products/${mine.id}`, supplierA, { price: 450 });
await check("12 supplier A lists own products", 200, "GET", "/products/mine", supplierA);
await check("12 supplier B updates A's product", 403, "PATCH", `/products/${mine.id}`, supplierB, { price: 1 });
await check("12 supplier updates a company product", 403, "PATCH", "/products/1", supplierA, { price: 1 });
await check("12 read-only scope tries to write", 403, "POST", "/products", readOnly, PRODUCT);
await check("12 supplier tries to set supplierId", 400, "POST", "/products", supplierA, { ...PRODUCT, supplierId: "x" });

const untouched = await check("refused writes changed nothing (1)", 200, "GET", `/products/${mine.id}`);
const first = await check("refused writes changed nothing (2)", 200, "GET", "/products/1");
if (untouched.price !== 450 || first.price !== before.price) { failures++; console.log("FAIL  data changed"); }

console.log(failures ? `${failures} failure(s)` : "All checks passed.");
process.exitCode = failures ? 1 : 0;
