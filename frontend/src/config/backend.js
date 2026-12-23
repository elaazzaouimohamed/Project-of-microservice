const gatewayUrl = (import.meta.env.VITE_GATEWAY_URL || "http://localhost:8180").replace(/\/+$/, "");

const BACKEND_MODE = {
  AUTH: "rest",
  CATALOG: "rest",
  INVENTORY: "rest",
  ORDERS: "rest",
  PAYMENTS: "rest",
  SHIPPING: "rest",
};

const API_URLS = Object.fromEntries(
  Object.keys(BACKEND_MODE).map((service) => [service, gatewayUrl]),
);

export { BACKEND_MODE, API_URLS };
