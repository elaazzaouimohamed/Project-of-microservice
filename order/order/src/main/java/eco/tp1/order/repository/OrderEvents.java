package eco.tp1.order.repository;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@Profile("lab")
@EnableScheduling
public class OrderEvents {
    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;

    public OrderEvents(JdbcClient jdbc, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    // Called in the MySQL transaction that applies the order change.
    public void record(String id, String type) {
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
