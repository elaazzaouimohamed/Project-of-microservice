package eco.tp1.shipping.dashboard;

import eco.tp1.shipping.model.ShipmentStatus;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

@Component
@Profile("dashboard")
public class ShipmentProjection {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public ShipmentProjection(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    @KafkaListener(topics = "${shipping.kafka.topic:shipments}", groupId = "${shipping.dashboard.group:dashboard-shipping}")
    public void receive(String json) {
        var event = mapper.readTree(json);
        String type = event.path("type").asString("");
        if (!type.equals("ShipmentCreated") && !type.equals("ShipmentStatusChanged")) return;
        String id = event.path("eventId").asString("");
        String orderId = event.path("orderId").asString("");
        if (id.isBlank() || orderId.isBlank()) throw new IllegalArgumentException("Missing eventId or orderId");
        String at = Instant.parse(event.path("occurredAt").asString()).toString();
        ShipmentStatus status = type.equals("ShipmentCreated") ? ShipmentStatus.PREPARING
                : ShipmentStatus.valueOf(event.path("status").asString());
        int version = event.path("version").asInt(switch (status) {
            case PREPARING -> 1;
            case SHIPPED, CANCELLED -> 2;
            case IN_TRANSIT -> 3;
            case DELIVERED -> 4;
        });
        if (jdbc.sql("INSERT INTO dashboard_events(event_id) VALUES (?) ON CONFLICT DO NOTHING")
                .param(id).update() == 0) return;
        jdbc.sql("""
                INSERT INTO dashboard_shipments(order_id, status, version, occurred_at)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """).params(orderId, status.name(), version, at).update();
        jdbc.sql("""
                UPDATE dashboard_shipments SET status=?, version=?, occurred_at=?
                WHERE order_id=? AND version < ?
                """).params(status.name(), version, at, orderId, version).update();
    }

    public record Summary(long pendingShipments, long totalShipments, String updatedAt) {}

    public Summary summary() {
        return jdbc.sql("""
                SELECT COUNT(CASE WHEN status IN ('PREPARING','SHIPPED','IN_TRANSIT') THEN 1 END),
                       COUNT(*), MAX(occurred_at) FROM dashboard_shipments
                """).query((rs, row) -> new Summary(rs.getLong(1), rs.getLong(2), rs.getString(3))).single();
    }
}
