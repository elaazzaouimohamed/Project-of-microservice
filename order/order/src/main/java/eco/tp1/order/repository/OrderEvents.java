package eco.tp1.order.repository;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.core.env.Environment;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@Profile("lab")
@EnableScheduling
public class OrderEvents {
    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;

    private final boolean postgres;

    public OrderEvents(JdbcClient jdbc, KafkaTemplate<String, String> kafka, Environment environment) {
        postgres = environment.matchesProfiles("postgres");
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    // Called in the transaction that applies the order change.
    public void record(String id, String type) {
        if (postgres) {
            if (!"OrderCreated".equals(type)) {
                jdbc.sql("UPDATE orders SET version = version + 1 WHERE id = :id").param("id", id).update();
            }
            jdbc.sql("""
                    INSERT INTO order_event_outbox (order_id, payload)
                    SELECT id, jsonb_build_object(
                        'eventId', :eventId, 'orderId', id, 'type', :type,
                        'eventType', :eventType, 'occurredAt', :at,
                        'userId', user_id, 'total', total, 'currency', 'MAD',
                        'status', status, 'version', version)
                    FROM orders WHERE id = :id
                    """).param("id", id).param("type", type)
                    .param("eventType", "ORDER_" + type.substring("Order".length()).toUpperCase(java.util.Locale.ROOT))
                    .param("at", Instant.now().toString()).param("eventId", UUID.randomUUID().toString()).update();
            return;
        }
        jdbc.sql("""
                INSERT INTO order_event_outbox (order_id, payload)
                SELECT id, JSON_MERGE_PATCH(
                    JSON_OBJECT('eventId', :eventId, 'orderId', id, 'type', :type, 'occurredAt', :at),
                    CASE :type WHEN 'OrderCreated' THEN JSON_OBJECT('userId', user_id, 'total', total)
                               WHEN 'OrderPaid' THEN JSON_OBJECT('total', total)
                               ELSE JSON_OBJECT() END)
                FROM orders WHERE id = :id
                """).param("id", id).param("type", type).param("at", Instant.now().toString())
                .param("eventId", UUID.randomUUID().toString()).update();
    }

    private record Pending(long seq, String orderId, String payload) {}

    @Scheduled(fixedDelay = 500)
    @Transactional(rollbackFor = Exception.class)
    public void publish() throws Exception {
        var pending = jdbc.sql("SELECT seq, order_id, payload FROM order_event_outbox ORDER BY seq LIMIT 10 FOR UPDATE")
                .query((rs, n) -> new Pending(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
        for (var event : pending) {
            kafka.send("orders", event.orderId(), event.payload()).get(6, TimeUnit.SECONDS);
            jdbc.sql("DELETE FROM order_event_outbox WHERE seq = :seq").param("seq", event.seq()).update();
        }
    }
}
