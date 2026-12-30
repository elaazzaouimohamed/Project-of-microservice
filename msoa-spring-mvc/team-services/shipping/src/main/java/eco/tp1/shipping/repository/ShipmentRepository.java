package eco.tp1.shipping.repository;

import eco.tp1.shipping.model.Address;
import eco.tp1.shipping.model.Shipment;
import eco.tp1.shipping.model.ShipmentStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class ShipmentRepository {

    private static final RowMapper<Shipment> MAPPER = (rs, rowNum) -> new Shipment(
            rs.getString("id"),
            rs.getString("order_id"),
            new Address(
                    rs.getString("recipient_name"),
                    rs.getString("address"),
                    rs.getString("city")),
            rs.getString("tracking_number"),
            ShipmentStatus.valueOf(rs.getString("status")),
            rs.getString("created_at"),
            rs.getString("updated_at"));

    private final JdbcClient jdbc;

    public ShipmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Shipment> findAll() {
        return jdbc.sql("""
                SELECT id, order_id, recipient_name, address, city, tracking_number, status, created_at, updated_at
                FROM shipments
                ORDER BY created_at DESC
                """)
                .query(MAPPER)
                .list();
    }

    public Optional<Shipment> findById(String id) {
        return jdbc.sql("""
                SELECT id, order_id, recipient_name, address, city, tracking_number, status, created_at, updated_at
                FROM shipments
                WHERE id = :id
                """)
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    /** Must be called inside the status-update transaction, before contacting Orders. */
    public Optional<Shipment> findByIdForUpdate(String id) {
        return jdbc.sql("SELECT * FROM shipments WHERE id = :id FOR UPDATE")
                .param("id", id).query(MAPPER).optional();
    }

    public Optional<Shipment> findByOrderId(String orderId) {
        return jdbc.sql("""
                SELECT id, order_id, recipient_name, address, city, tracking_number, status, created_at, updated_at
                FROM shipments
                WHERE order_id = :orderId
                """)
                .param("orderId", orderId)
                .query(MAPPER)
                .optional();
    }

    public void insert(Shipment shipment) {
        jdbc.sql("""
                INSERT INTO shipments (
                    id, order_id, recipient_name, address, city, tracking_number, status, created_at, updated_at
                ) VALUES (
                    :id, :orderId, :recipientName, :address, :city, :trackingNumber, :status, :createdAt, :updatedAt
                )
                """)
                .param("id", shipment.id())
                .param("orderId", shipment.orderId())
                .param("recipientName", shipment.address().name())
                .param("address", shipment.address().address())
                .param("city", shipment.address().city())
                .param("trackingNumber", shipment.trackingNumber())
                .param("status", shipment.status().name())
                .param("createdAt", shipment.createdAt())
                .param("updatedAt", shipment.updatedAt())
                .update();
    }

    public boolean updateStatus(String id, ShipmentStatus expected, ShipmentStatus next, String updatedAt) {
        int updated = jdbc.sql("""
                UPDATE shipments
                SET status = :next, updated_at = :updatedAt
                WHERE id = :id AND status = :expected
                """)
                .param("id", id)
                .param("expected", expected.name())
                .param("next", next.name())
                .param("updatedAt", updatedAt)
                .update();
        return updated == 1;
    }

    public Optional<String> processedOrderId(String messageId) {
        return jdbc.sql("SELECT order_id FROM processed_messages WHERE message_id = :messageId")
                .param("messageId", messageId).query(String.class).optional();
    }

    public boolean lockOrder(String orderId) {
        jdbc.sql("INSERT INTO shipment_orders(order_id) VALUES (?) ON CONFLICT DO NOTHING")
                .param(orderId).update();
        return jdbc.sql("SELECT cancelled FROM shipment_orders WHERE order_id = ? FOR UPDATE")
                .param(orderId).query(Boolean.class).single();
    }

    public void blockOrder(String orderId) {
        jdbc.sql("UPDATE shipment_orders SET cancelled = TRUE WHERE order_id = ?")
                .param(orderId).update();
    }

    public boolean markMessageProcessed(String messageId, String orderId, String processedAt) {
        return jdbc.sql("""
                INSERT INTO processed_messages (message_id, order_id, processed_at)
                VALUES (:messageId, :orderId, :processedAt) ON CONFLICT DO NOTHING
                """)
                .param("messageId", messageId)
                .param("orderId", orderId)
                .param("processedAt", processedAt)
                .update() == 1;
    }
}
