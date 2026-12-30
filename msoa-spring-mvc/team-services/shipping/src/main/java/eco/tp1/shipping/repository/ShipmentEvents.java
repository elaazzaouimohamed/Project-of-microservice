package eco.tp1.shipping.repository;

import eco.tp1.shipping.model.Shipment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Transactional outbox + Kafka relay for the shipments topic (Section 16). */
@Component
@Profile("lab")
public class ShipmentEvents {

    private static final DateTimeFormatter ISO_MILLIS_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final String topic;

    public ShipmentEvents(JdbcClient jdbc,
                          KafkaTemplate<String, String> kafka,
                          ObjectMapper objectMapper,
                          @Value("${shipping.kafka.topic:shipments}") String topic) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    public void recordCreated(Shipment shipment) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("type", "ShipmentCreated");
        payload.put("orderId", shipment.orderId());
        payload.put("occurredAt", ISO_MILLIS_UTC.format(Instant.now()));
        payload.put("shipmentId", shipment.id());
        payload.put("trackingNumber", shipment.trackingNumber());
        payload.put("status", "PREPARING");
        payload.put("version", 1);
        enqueue(shipment.orderId(), payload);
    }

    public void recordStatusChanged(Shipment shipment) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("type", "ShipmentStatusChanged");
        payload.put("orderId", shipment.orderId());
        payload.put("occurredAt", ISO_MILLIS_UTC.format(Instant.now()));
        payload.put("shipmentId", shipment.id());
        payload.put("status", shipment.status().name());
        // The state machine is acyclic. Cancellation and dispatch are mutually exclusive.
        payload.put("version", switch (shipment.status()) {
            case PREPARING -> 1;
            case SHIPPED, CANCELLED -> 2;
            case IN_TRANSIT -> 3;
            case DELIVERED -> 4;
        });
        enqueue(shipment.orderId(), payload);
    }

    private void enqueue(String orderId, Map<String, Object> event) {
        String json = objectMapper.writeValueAsString(event);
        jdbc.sql("INSERT INTO shipment_event_outbox (order_id, payload) VALUES (:orderId, :payload)")
                .param("orderId", orderId)
                .param("payload", json)
                .update();
    }

    private record Pending(long seq, String orderId, String payload) {
    }

    @Scheduled(fixedDelay = 500)
    @Transactional(rollbackFor = Exception.class)
    public void publish() throws Exception {
        var pending = jdbc.sql("SELECT seq, order_id, payload FROM shipment_event_outbox ORDER BY seq LIMIT 10 FOR UPDATE")
                .query((rs, n) -> new Pending(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .list();
        for (var event : pending) {
            kafka.send(topic, event.orderId(), event.payload()).get(6, TimeUnit.SECONDS);
            jdbc.sql("DELETE FROM shipment_event_outbox WHERE seq = :seq")
                    .param("seq", event.seq())
                    .update();
        }
    }
}
