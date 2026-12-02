#!/usr/bin/env bash
# Simple end-to-end scenario for the Orders service (port 8084).
# Prerequisites: `node examples/stubs.mjs` and the Orders service are running.
O=http://localhost:8084/api/orders
S=http://localhost:8083/api/inventory
JSON='Content-Type: application/json'

echo "== 1. Stock of product 1 before";           curl -s $S/1; echo
echo "== 2. Create an order (2 x product 1)"
ORDER=$(curl -s -X POST $O -H "$JSON" -d '{
  "userId":"user-1",
  "customer":{"name":"Demo Customer","address":"123 Main Street","city":"Casablanca"},
  "items":[{"productId":1,"quantity":2}]}')
echo "$ORDER"
ID=$(echo "$ORDER" | sed -E 's/.*"id":"([^"]+)".*/\1/')

echo "== 3. Stock after reservation (expected 10)"; curl -s $S/1; echo
echo "== 4. Orders of user-1";                     curl -s "$O?userId=user-1"; echo
echo "== 5. Payment succeeded -> PAID";            curl -s -X PATCH $O/$ID/status -H "$JSON" -d '{"status":"PAID"}'; echo
echo "== 6. Invalid transition PAID -> DELIVERED (expected 409)"
curl -s -w ' [HTTP %{http_code}]' -X PATCH $O/$ID/status -H "$JSON" -d '{"status":"DELIVERED"}'; echo
echo "== 7. Order too big (expected 409, nothing reserved)"
curl -s -w ' [HTTP %{http_code}]' -X POST $O -H "$JSON" -d '{"userId":"user-1","customer":{"name":"A","address":"B","city":"C"},"items":[{"productId":1,"quantity":999}]}'; echo
echo "== 8. Cancel the order";                    curl -s -X POST $O/$ID/cancel; echo
echo "== 9. Stock after cancellation (expected 12)"; curl -s $S/1; echo
echo "== 10. Cancel again (expected 409)"
curl -s -w ' [HTTP %{http_code}]' -X POST $O/$ID/cancel; echo
echo "== 11. Unknown order (expected 404)"
curl -s -w ' [HTTP %{http_code}]' $O/does-not-exist; echo
