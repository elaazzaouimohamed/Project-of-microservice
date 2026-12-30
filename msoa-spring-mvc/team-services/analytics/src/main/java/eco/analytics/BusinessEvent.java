package eco.analytics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;

record BusinessEvent(String id, String type, String orderId, Instant at, BigDecimal revenue) {
    private static final Map<String, String> TOPICS = Map.ofEntries(
            Map.entry("OrderCreated", "orders"),
            Map.entry("OrderPaid", "orders"),
            Map.entry("OrderCancelled", "orders"),
            Map.entry("PaymentSucceeded", "payments"),
            Map.entry("PaymentFailed", "payments"),
            Map.entry("PaymentRefunded", "payments"),
            Map.entry("ShipmentCreated", "shipments"),
            Map.entry("ShipmentStatusChanged", "shipments"),
            Map.entry("StockSnapshot", "inventory-events"),
            Map.entry("StockReserved", "inventory-events"),
            Map.entry("StockReleased", "inventory-events"));
    private static final Set<String> STATUSES = Set.of("PREPARING", "SHIPPED", "IN_TRANSIT", "DELIVERED", "CANCELLED");

    static BusinessEvent parse(ObjectMapper json, String topic, String value) {
        if (value == null || value.isBlank() || value.contains("\\u0000")) throw invalid("invalid JSON");
        JsonNode node;
        try {
            node = json.readTree(value);
        } catch (JacksonException ex) {
            throw invalid("invalid JSON");
        }
        if (node == null || !node.isObject()) throw invalid("invalid JSON object");
        String type = field(node, "type");
        if (!topic.equals(TOPICS.get(type))) throw invalid("unknown type or wrong topic");
        String id = field(node, "eventId");
        String order = topic.equals("inventory-events") ? "" : field(node, "orderId");
        if (topic.equals("inventory-events") &&
                (!node.path("productId").isIntegralNumber() || node.path("productId").asInt() <= 0
                 || !node.path("quantity").isIntegralNumber() || node.path("quantity").asInt() < 0)) {
            throw invalid("invalid stock event");
        }
        if (id.length() > 64 || order.length() > 64) throw invalid("identifier too long");
        Instant time;
        try {
            time = Instant.parse(field(node, "occurredAt"));
            if (time.isBefore(Instant.parse("0001-01-01T00:00:00Z")) ||
                    !time.isBefore(Instant.parse("+10000-01-01T00:00:00Z"))) throw invalid("date range");
        } catch (DateTimeParseException e) {
            throw invalid("invalid occurredAt");
        }
        BigDecimal revenue = BigDecimal.ZERO;
        switch (type) {
            case "OrderCreated" -> { field(node, "userId"); money(node, "total"); }
            case "OrderPaid" -> money(node, "total");
            case "PaymentSucceeded" -> {
                field(node, "paymentId");
                if (!Set.of("CARD", "CASH").contains(field(node, "method"))) throw invalid("invalid method");
                revenue = money(node, "amount");
            }
            case "PaymentRefunded" -> { field(node, "paymentId"); revenue = money(node, "amount").negate(); }
            case "PaymentFailed" -> { field(node, "paymentId"); field(node, "reason"); }
            case "ShipmentCreated" -> { field(node, "shipmentId"); field(node, "trackingNumber"); }
            case "ShipmentStatusChanged" -> {
                field(node, "shipmentId");
                if (!STATUSES.contains(field(node, "status"))) throw invalid("invalid status");
            }
        }
        return new BusinessEvent(id, type, order, time, revenue);
    }

    private static String field(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (!value.isString() || value.asString().isBlank()) throw invalid("missing or invalid " + name);
        return value.asString();
    }

    private static BigDecimal money(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (!value.isNumber()) throw invalid("missing or invalid " + name);
        BigDecimal amount = value.decimalValue().stripTrailingZeros();
        if (amount.signum() < 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 10)
            throw invalid("invalid amount");
        return amount;
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }
}
