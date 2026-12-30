package eco.analytics;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class EventStore {
    private final JdbcClient db;
    private final ObjectMapper mapper;

    EventStore(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.mapper = json.rebuild().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    @KafkaListener(topics = {"orders", "payments", "shipments", "inventory-events"})
    @Transactional
    public void consume(ConsumerRecord<String, String> record) {
        BusinessEvent e;
        try {
            e = BusinessEvent.parse(mapper, record.topic(), record.value());
        } catch (IllegalArgumentException invalid) {
            db.sql("""
                INSERT INTO rejected_events(topic,partition_id,record_offset,reason)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """).params(record.topic(), record.partition(), record.offset(), invalid.getMessage()).update();
            return;
        }
        int inserted = db.sql("""
                INSERT INTO events(event_id,topic,type,order_id,occurred_at,payload)
                VALUES (?,?,?,?,?,CAST(? AS jsonb)) ON CONFLICT (event_id) DO NOTHING
                """).params(e.id(), record.topic(), e.type(), e.orderId(), e.at().atOffset(ZoneOffset.UTC), record.value()).update();
        if (inserted == 0) return;
        db.sql("""
                INSERT INTO kpi_daily(day,orders_created,orders_paid,orders_cancelled,revenue)
                VALUES (?,?,?,?,?) ON CONFLICT (day) DO UPDATE SET
                  orders_created=kpi_daily.orders_created+excluded.orders_created,
                  orders_paid=kpi_daily.orders_paid+excluded.orders_paid,
                  orders_cancelled=kpi_daily.orders_cancelled+excluded.orders_cancelled,
                  revenue=kpi_daily.revenue+excluded.revenue
                """).params(e.at().atOffset(ZoneOffset.UTC).toLocalDate(),
                        e.type().equals("OrderCreated") ? 1 : 0, e.type().equals("OrderPaid") ? 1 : 0,
                        e.type().equals("OrderCancelled") ? 1 : 0, e.revenue()).update();
    }

    @Transactional
    public void rebuild() {
        // Block new inserts just for the atomic rebuild. Readers retain the last committed view.
        db.sql("LOCK TABLE events IN SHARE ROW EXCLUSIVE MODE").update();
        db.sql("DELETE FROM kpi_daily").update();
        db.sql("""
            INSERT INTO kpi_daily(day,orders_created,orders_paid,orders_cancelled,revenue)
            SELECT (occurred_at AT TIME ZONE 'UTC')::date,
                   count(*) FILTER (WHERE type='OrderCreated'),
                   count(*) FILTER (WHERE type='OrderPaid'),
                   count(*) FILTER (WHERE type='OrderCancelled'),
                   sum(CASE WHEN type='PaymentSucceeded' THEN (payload->>'amount')::numeric
                            WHEN type='PaymentRefunded' THEN -(payload->>'amount')::numeric ELSE 0 END)
            FROM events GROUP BY 1
            """).update();
    }

    public record Summary(long ordersCreated, long ordersPaid, long ordersCancelled, BigDecimal revenue, Instant lastEventAt) {}
    public record Day(LocalDate day, long ordersCreated, long ordersPaid, long ordersCancelled, BigDecimal revenue) {}

    public Summary summary() {
        return db.sql("""
            SELECT coalesce(sum(orders_created),0),coalesce(sum(orders_paid),0),
                   coalesce(sum(orders_cancelled),0),coalesce(sum(revenue),0),
                   (SELECT max(occurred_at) FROM events) FROM kpi_daily
            """).query((rs,n) -> new Summary(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getBigDecimal(4),
                        rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant())).single();
    }

    public record Dashboard(long customers, long orders, long successfulPayments, BigDecimal netRevenue,
                            String currency, long outOfStock, long pendingShipments, Instant updatedAt) {}

    public Dashboard dashboard() {
        return db.sql("""
                WITH stock AS (
                    SELECT DISTINCT ON (payload->>'productId') payload
                    FROM events WHERE topic='inventory-events'
                    ORDER BY payload->>'productId', occurred_at DESC, event_id DESC
                ), shipments AS (
                    SELECT DISTINCT ON (payload->>'shipmentId') type,payload
                    FROM events WHERE topic='shipments'
                    ORDER BY payload->>'shipmentId', occurred_at DESC, event_id DESC
                )
                SELECT count(DISTINCT payload->>'userId') FILTER (WHERE type='OrderCreated'),
                    count(*) FILTER (WHERE type='OrderCreated'),
                    count(DISTINCT payload->>'paymentId') FILTER (WHERE type='PaymentSucceeded'),
                    coalesce(sum(CASE WHEN type='PaymentSucceeded' THEN (payload->>'amount')::numeric
                                      WHEN type='PaymentRefunded' THEN -(payload->>'amount')::numeric ELSE 0 END),0),
                    (SELECT count(*) FROM stock WHERE (payload->>'quantity')::int=0),
                    (SELECT count(*) FROM shipments
                        WHERE coalesce(payload->>'status', CASE WHEN type='ShipmentCreated' THEN 'PREPARING' END)='PREPARING'),
                    coalesce(max(occurred_at), statement_timestamp())
                FROM events
                """).query((rs, i) -> new Dashboard(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                        rs.getBigDecimal(4), "MAD", rs.getLong(5), rs.getLong(6), rs.getTimestamp(7).toInstant())).single();
    }

    public List<Day> daily() {
        return db.sql("""
            SELECT day,orders_created,orders_paid,orders_cancelled,revenue
            FROM kpi_daily ORDER BY day DESC LIMIT 30
            """).query((rs,n) -> new Day(rs.getObject(1, LocalDate.class),rs.getLong(2),
                        rs.getLong(3),rs.getLong(4),rs.getBigDecimal(5))).list();
    }

    public String events(String type, String orderId, int limit, int offset) {
        String sql = "SELECT payload::text FROM events WHERE 1=1";
        if (!type.isBlank()) sql += " AND type=:type";
        if (!orderId.isBlank()) sql += " AND order_id=:orderId";
        var query = db.sql(sql + " ORDER BY occurred_at DESC,event_id DESC LIMIT :n OFFSET :skip")
                .param("n",limit).param("skip",offset);
        if (!type.isBlank()) query.param("type",type);
        if (!orderId.isBlank()) query.param("orderId",orderId);
        return "[" + String.join(",", query.query(String.class).list()) + "]";
    }

    public long rejected() {
        return db.sql("SELECT count(*) FROM rejected_events").query(Long.class).single();
    }
}
