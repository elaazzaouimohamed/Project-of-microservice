package ma.msoa.orders;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static ma.msoa.orders.OrderModels.*;

@Repository
class OrderStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    OrderStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Order find(String id, boolean lock) {
        return jdbc.query("SELECT * FROM orders WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
                        this::map, id).stream().findFirst()
                .orElseThrow(() -> new ApiError(404, "Order not found: " + id));
    }

    List<Order> list(String userId) {
        return jdbc.query("SELECT * FROM orders WHERE user_id = ? ORDER BY created_at DESC, id DESC",
                this::map, userId);
    }

    void insert(Order order) {
        jdbc.update("""
                INSERT INTO orders (id, user_id, customer_name, address, city, total, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, order.id(), order.userId(), order.customer().name(), order.customer().address(),
                order.customer().city(), order.total(), order.status().name(), order.createdAt().atOffset(ZoneOffset.UTC));
        for (int line = 0; line < order.items().size(); line++) {
            Item item = order.items().get(line);
            jdbc.update("INSERT INTO order_items VALUES (?, ?, ?, ?, ?, ?)",
                    order.id(), line, item.productId(), item.name(), item.price(), item.quantity());
        }
        event(order.id(), "OrderCreated", Map.of("userId", order.userId(), "total", order.total()));
    }

    Order transition(Order current, Status target, boolean paymentFailed) {
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", target.name(), current.id());
        if (target == Status.PAID) {
            event(current.id(), "OrderPaid", Map.of("total", current.total()));
        }
        if (target == Status.CANCELLED) {
            event(current.id(), "OrderCancelled", paymentFailed ? Map.of("reason", "Payment failed") : Map.of());
        }
        return new Order(current.id(), current.userId(), current.customer(), current.items(),
                current.total(), target, current.createdAt());
    }

    private Order map(ResultSet row, int index) throws SQLException {
        String id = row.getString("id");
        List<Item> items = jdbc.query("SELECT * FROM order_items WHERE order_id = ? ORDER BY line_number",
                (item, line) -> new Item(item.getInt("product_id"), item.getString("name"),
                        item.getBigDecimal("price"), item.getInt("quantity")), id);
        return new Order(id, row.getString("user_id"),
                new Customer(row.getString("customer_name"), row.getString("address"), row.getString("city")),
                items, row.getBigDecimal("total"), Status.valueOf(row.getString("status")),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private void event(String orderId, String type, Map<String, Object> properties) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", UUID.randomUUID().toString());
        event.put("type", type);
        event.put("orderId", orderId);
        event.put("occurredAt", java.time.Instant.now().toString());
        event.putAll(properties);
        try {
            jdbc.update("INSERT INTO order_outbox (order_id, payload) VALUES (?, ?)",
                    orderId, json.writeValueAsString(event));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot serialize order event", error);
        }
    }
}
