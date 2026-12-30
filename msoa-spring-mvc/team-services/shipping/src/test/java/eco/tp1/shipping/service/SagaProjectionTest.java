package eco.tp1.shipping.service;

import eco.tp1.shipping.dashboard.ShipmentProjection;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.exception.ApiException;
import eco.tp1.shipping.messaging.OrderCancellationListener;
import eco.tp1.shipping.model.ShipmentStatus;
import eco.tp1.shipping.client.OrdersClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"shipping.events.scheduling.enabled=false", "spring.rabbitmq.listener.simple.auto-startup=false"})
@ActiveProfiles({"test", "lab"})
class SagaProjectionTest {
    @Autowired ShipmentService service;
    @Autowired OrderCancellationListener listener;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper mapper;
    @MockitoBean OrdersClient orders;

    private String nextId() { return UUID.randomUUID().toString(); }
    private void deliver(String id) {
        service.createFromQueue(new ShipmentRequestedMessage(nextId(), "ShipmentRequested", id, "1 rue A, Rabat", null));
    }

    @Test void cancellationBeforeDelayedPaymentSurvivesRedelivery() {
        String id = nextId();
        String json = "{\"type\":\"OrderCancelled\",\"orderId\":\"" + id + "\"}";
        listener.receive(json);
        listener.receive(json);
        deliver(id);
        deliver(id);
        assertThatThrownBy(() -> service.getByOrderId(id)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(404));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM shipment_event_outbox WHERE order_id=?")
                .param(id).query(Integer.class).single()).isZero();
    }

    @Test void cannotCompensateAnAlreadyDispatchedShipment() {
        String id = nextId();
        deliver(id);
        service.updateStatus(service.getByOrderId(id).id(), "SHIPPED");
        assertThatThrownBy(() -> service.cancelOrder(id)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(409));
        assertThat(service.getByOrderId(id).status()).isEqualTo(ShipmentStatus.SHIPPED);
    }

    @Test @Sql("/dashboard.sql")
    void compensatesOnceAndReplayCannotReopenTheDashboardEntry() {
        String id = nextId();
        deliver(id);
        service.cancelOrder(id);
        service.cancelOrder(id);
        var events = jdbc.sql("SELECT payload FROM shipment_event_outbox WHERE order_id=? ORDER BY seq")
                .param(id).query(String.class).list();
        assertThat(events).hasSize(2);
        var projection = new ShipmentProjection(jdbc, mapper);
        var before = projection.summary();
        projection.receive(events.getFirst());
        assertThat(projection.summary().pendingShipments()).isEqualTo(before.pendingShipments() + 1);
        projection.receive(events.getLast());
        events.forEach(projection::receive);
        projection.receive(events.getFirst().replace(mapper.readTree(events.getFirst()).get("eventId").asString(), nextId()));
        assertThat(projection.summary().pendingShipments()).isEqualTo(before.pendingShipments());
        assertThat(projection.summary().totalShipments()).isEqualTo(before.totalShipments() + 1);
    }
}
