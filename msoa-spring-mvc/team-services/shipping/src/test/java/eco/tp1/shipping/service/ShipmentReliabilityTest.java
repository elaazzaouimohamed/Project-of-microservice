package eco.tp1.shipping.service;

import eco.tp1.shipping.client.OrdersClient;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.dto.CreateShipmentRequest;
import eco.tp1.shipping.model.Address;
import eco.tp1.shipping.exception.ApiException;
import eco.tp1.shipping.model.ShipmentStatus;
import eco.tp1.shipping.repository.ShipmentEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {"shipping.events.scheduling.enabled=false",
        "spring.rabbitmq.listener.simple.auto-startup=false"})
@ActiveProfiles({"test", "lab"})
class ShipmentReliabilityTest {
    @Autowired ShipmentService service;
    @MockitoSpyBean ShipmentEvents events;
    @Autowired JdbcClient jdbc;
    @MockitoBean OrdersClient orders;
    @MockitoBean KafkaTemplate<String, String> kafka;

    @BeforeEach
    void clearOutbox() { jdbc.sql("DELETE FROM shipment_event_outbox").update(); }

    private ShipmentRequestedMessage message(String messageId, String orderId) {
        return new ShipmentRequestedMessage(messageId, "ShipmentRequested", orderId, "1 rue A, Rabat", null);
    }

    @Test
    void rejectsInvalidMessagesWithoutPersistence() {
        String orderId = UUID.randomUUID().toString();
        assertThatThrownBy(() -> service.createFromQueue(message(null, orderId)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createFromQueue(message("x".repeat(65), orderId)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createFromQueue(new ShipmentRequestedMessage(
                "m", "ShipmentRequested", orderId, "", null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getByOrderId(orderId)).isInstanceOf(ApiException.class);
        assertThat(outboxCount()).isZero();
    }

    @Test
    void rejectsMessageIdReusedForDifferentOrder() {
        String id = UUID.randomUUID().toString();
        service.createFromQueue(message(id, "first-" + id));
        assertThatThrownBy(() -> service.createFromQueue(message(id, "second-" + id)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getByOrderId("second-" + id)).isInstanceOf(ApiException.class);
        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test
    void failedOutboxWriteRollsBackShipmentAndMessageClaim() {
        String id = UUID.randomUUID().toString();
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("outbox unavailable"))
                .when(events).recordCreated(any());
        assertThatThrownBy(() -> service.createFromQueue(message(id, id)))
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
        assertThatThrownBy(() -> service.getByOrderId(id)).isInstanceOf(ApiException.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM processed_messages WHERE message_id = :id")
                .param("id", id).query(Integer.class).single()).isZero();
        assertThat(outboxCount()).isZero();
    }

    @Test
    void concurrentDeliveriesCreateOneShipmentAndOneEvent() throws Exception {
        String id = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 4; i++) {
                futures.add(executor.submit(() -> {
                    try { start.await(); } catch (InterruptedException ex) { throw new RuntimeException(ex); }
                    service.createFromQueue(message(id, id));
                }));
            }
            start.countDown();
            for (var future : futures) future.get(10, TimeUnit.SECONDS);
        }
        service.createFromQueue(message("other-" + id, id));
        assertThat(service.getByOrderId(id).status()).isEqualTo(ShipmentStatus.PREPARING);
        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test
    void concurrentRestAndDistinctMessagesCreateOneShipmentAndOneEvent() throws Exception {
        String id = UUID.randomUUID().toString();
        when(orders.getOrderStatus(id)).thenReturn("PAID");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 4; i++) {
                int worker = i;
                futures.add(executor.submit(() -> {
                    try { start.await(); } catch (InterruptedException ex) { throw new RuntimeException(ex); }
                    if (worker < 2) {
                        service.createShipment(new CreateShipmentRequest(id, new Address("Hajar", "1 rue A", "Rabat")));
                    } else {
                        service.createFromQueue(message(worker + "-" + id, id));
                    }
                }));
            }
            start.countDown();
            for (var future : futures) future.get(10, TimeUnit.SECONDS);
        }
        assertThat(service.getByOrderId(id).status()).isEqualTo(ShipmentStatus.PREPARING);
        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test
    void ordersFailureRollsBackStatusAndEvent() {
        String id = UUID.randomUUID().toString();
        service.createFromQueue(message(id, id));
        var shipment = service.getByOrderId(id);
        doThrow(ApiException.unavailable("offline")).when(orders).updateOrderStatus(id, "SHIPPED");
        assertThatThrownBy(() -> service.updateStatus(shipment.id(), "SHIPPED")).isInstanceOf(ApiException.class);
        assertThat(service.getByOrderId(id)).isEqualTo(shipment);
        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test
    void simultaneousShipAndCancelCannotDesynchronizeOrders() throws Exception {
        String id = UUID.randomUUID().toString();
        service.createFromQueue(message(id, id));
        String shipmentId = service.getByOrderId(id).id();
        var enteredOrders = new CountDownLatch(1);
        var finishOrders = new CountDownLatch(1);
        doAnswer(invocation -> {
            enteredOrders.countDown();
            if (!finishOrders.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
            return null;
        }).when(orders).updateOrderStatus(id, "SHIPPED");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var shipped = executor.submit(() -> service.updateStatus(shipmentId, "SHIPPED"));
            assertThat(enteredOrders.await(5, TimeUnit.SECONDS)).isTrue();
            var cancelStarted = new CountDownLatch(1);
            var cancelled = executor.submit(() -> {
                cancelStarted.countDown();
                assertThatThrownBy(() -> service.updateStatus(shipmentId, "CANCELLED"))
                        .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getStatus().value()).isEqualTo(409));
            });
            assertThat(cancelStarted.await(5, TimeUnit.SECONDS)).isTrue();
            finishOrders.countDown();
            shipped.get(10, TimeUnit.SECONDS);
            cancelled.get(10, TimeUnit.SECONDS);
        } finally { finishOrders.countDown(); }
        assertThat(service.getByOrderId(id).status()).isEqualTo(ShipmentStatus.SHIPPED);
        verify(orders, times(1)).updateOrderStatus(id, "SHIPPED");
        assertThat(outboxCount()).isEqualTo(2);
    }

    @Test
    void kafkaOutageRetainsEventsAndRetryPreservesOrderAndIds() throws Exception {
        String id = UUID.randomUUID().toString();
        service.createFromQueue(message(id, id));
        service.updateStatus(service.getByOrderId(id).id(), "CANCELLED");
        var payloads = jdbc.sql("SELECT payload FROM shipment_event_outbox ORDER BY seq").query(String.class).list();
        when(kafka.send(eq("shipments"), eq(id), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("offline")));
        assertThatThrownBy(() -> events.publish()).hasCauseInstanceOf(RuntimeException.class);
        assertThat(outboxCount()).isEqualTo(2);
        clearInvocations(kafka);
        when(kafka.send(eq("shipments"), eq(id), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        events.publish();
        var order = inOrder(kafka);
        order.verify(kafka).send("shipments", id, payloads.get(0));
        order.verify(kafka).send("shipments", id, payloads.get(1));
        assertThat(outboxCount()).isZero();
    }

    private int outboxCount() {
        return jdbc.sql("SELECT COUNT(*) FROM shipment_event_outbox").query(Integer.class).single();
    }
}
