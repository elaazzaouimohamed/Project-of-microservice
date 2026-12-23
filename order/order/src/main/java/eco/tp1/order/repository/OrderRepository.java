package eco.tp1.order.repository;

import eco.tp1.order.model.Customer;
import eco.tp1.order.model.Order;
import eco.tp1.order.model.OrderItem;
import eco.tp1.order.model.OrderStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

@Repository
public class OrderRepository {

    private final JdbcClient jdbc;
    private final Optional<OrderEvents> events;

    public OrderRepository(JdbcClient jdbc, Optional<OrderEvents> events) {
        this.events = events;
        this.jdbc = jdbc;
    }

    public List<Order> findByUserId(String userId) {
        return jdbc.sql("SELECT * FROM orders WHERE user_id = :userId ORDER BY created_at DESC")
                .param("userId", userId)
                .query(this::mapOrder)
                .list()
                .stream().map(this::withItems).toList();
    }

    public Optional<Order> findById(String id) {
        return jdbc.sql("SELECT * FROM orders WHERE id = :id")
                .param("id", id)
                .query(this::mapOrder)
                .optional()
                .map(this::withItems);
    }

    @Transactional
    public void insert(Order order) {
        jdbc.sql("""
                INSERT INTO orders (id, user_id, customer_name, customer_address, customer_city, total, status, created_at)
                VALUES (:id, :userId, :name, :address, :city, :total, :status, :createdAt)
                """)
                .param("id", order.id())
                .param("userId", order.userId())
                .param("name", order.customer().name())
                .param("address", order.customer().address())
                .param("city", order.customer().city())
                .param("total", order.total())
                .param("status", order.status().name())
                .param("createdAt", order.createdAt())
                .update();

        for (OrderItem item : order.items()) {
            jdbc.sql("""
                    INSERT INTO order_items (order_id, product_id, name, price, quantity)
                    VALUES (:orderId, :productId, :name, :price, :quantity)
                    """)
                    .param("orderId", order.id())
                    .param("productId", item.productId())
                    .param("name", item.name())
                    .param("price", item.price())
                    .param("quantity", item.quantity())
                    .update();
        }
        events.ifPresent(outbox -> outbox.record(order.id(), "OrderCreated"));
    }

    /**
     * Compare-and-set: the status changes only if it still equals {@code expected}.
     * Guarantees that two concurrent requests (e.g. a double cancellation) cannot both succeed.
     */
    @Transactional
    public boolean updateStatus(String id, OrderStatus expected, OrderStatus next) {
        int rows = jdbc.sql("UPDATE orders SET status = :next WHERE id = :id AND status = :expected")
                .param("next", next.name())
                .param("id", id)
                .param("expected", expected.name())
                .update();
        if (rows == 1) {
            events.ifPresent(outbox -> outbox.record(id, switch (next) {
                case PAID -> "OrderPaid";
                case SHIPPED -> "OrderShipped";
                case DELIVERED -> "OrderDelivered";
                case CANCELLED -> "OrderCancelled";
                case PENDING_PAYMENT -> throw new IllegalStateException("Invalid return to pending payment");
            }));
        }
        return rows == 1;
    }

    /** Maps the order row only; items are loaded afterwards (the pool holds a single SQLite connection). */
    private Order mapOrder(ResultSet rs, int rowNum) throws SQLException {
        return new Order(
                rs.getString("id"),
                rs.getString("user_id"),
                new Customer(
                        rs.getString("customer_name"),
                        rs.getString("customer_address"),
                        rs.getString("customer_city")),
                List.of(),
                rs.getDouble("total"),
                OrderStatus.valueOf(rs.getString("status")),
                rs.getString("created_at"));
    }

    private Order withItems(Order o) {
        List<OrderItem> items = jdbc.sql("SELECT * FROM order_items WHERE order_id = :id ORDER BY id")
                .param("id", o.id())
                .query((r, n) -> new OrderItem(
                        r.getLong("product_id"),
                        r.getString("name"),
                        r.getDouble("price"),
                        r.getInt("quantity")))
                .list();
        return new Order(o.id(), o.userId(), o.customer(), items, o.total(), o.status(), o.createdAt());
    }
}
