package eco.tp1.shipping.repository;

import eco.tp1.shipping.model.Address;
import eco.tp1.shipping.model.Shipment;
import eco.tp1.shipping.model.ShipmentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "shipping.events.scheduling.enabled=false",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@ActiveProfiles({"test", "lab"})
class ShipmentEventsTest {

    @Autowired
    private ShipmentEvents events;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    @SuppressWarnings("unchecked")
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void recordsAndPublishesCreatedAndStatusChangedEvents() throws Exception {
        jdbc.sql("DELETE FROM shipment_event_outbox").update();

        Shipment shipment = new Shipment(
                "ship-evt-1",
                "order-evt-1",
                new Address("Hajar", "1 rue A", "Casablanca"),
                "MSOA-SHIPEVT1",
                ShipmentStatus.PREPARING,
                "2026-12-10T05:00:00.000Z",
                "2026-12-10T05:00:00.000Z");

        events.recordCreated(shipment);
        Shipment shipped = new Shipment(
                shipment.id(), shipment.orderId(), shipment.address(),
                shipment.trackingNumber(), ShipmentStatus.SHIPPED,
                shipment.createdAt(), "2026-12-10T05:05:00.000Z");
        events.recordStatusChanged(shipped);

        var rows = jdbc.sql("SELECT payload FROM shipment_event_outbox ORDER BY seq")
                .query(String.class)
                .list();
        assertThat(rows).hasSize(2);

        JsonNode createdJson = objectMapper.readTree(rows.get(0));
        assertThat(createdJson.get("type").asString()).isEqualTo("ShipmentCreated");
        assertThat(createdJson.get("orderId").asString()).isEqualTo("order-evt-1");
        assertThat(createdJson.get("shipmentId").asString()).isEqualTo("ship-evt-1");
        assertThat(createdJson.get("trackingNumber").asString()).isEqualTo("MSOA-SHIPEVT1");
        assertThat(createdJson.get("eventId").asString()).isNotBlank();
        assertThat(createdJson.get("occurredAt").asString()).isNotBlank();

        JsonNode changedJson = objectMapper.readTree(rows.get(1));
        assertThat(changedJson.get("type").asString()).isEqualTo("ShipmentStatusChanged");
        assertThat(changedJson.get("status").asString()).isEqualTo("SHIPPED");

        when(kafkaTemplate.send(eq("shipments"), eq("order-evt-1"), eq(rows.get(0))))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(kafkaTemplate.send(eq("shipments"), eq("order-evt-1"), eq(rows.get(1))))
                .thenReturn(CompletableFuture.completedFuture(null));

        events.publish();

        verify(kafkaTemplate).send("shipments", "order-evt-1", rows.get(0));
        verify(kafkaTemplate).send("shipments", "order-evt-1", rows.get(1));

        Integer remaining = jdbc.sql("SELECT COUNT(*) FROM shipment_event_outbox")
                .query(Integer.class)
                .single();
        assertThat(remaining).isZero();
    }
}
