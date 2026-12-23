package eco.tp1.order;

import eco.tp1.order.model.*;
import eco.tp1.order.client.InventoryClient;
import eco.tp1.order.service.OrderService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.Mockito.*;
import eco.tp1.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles({"lab", "postgres"})
@EnabledIfEnvironmentVariable(named = "ORDERS_PG_TEST", matches = "true")
@Transactional
class PostgresOrdersTest {
    @MockitoBean
    InventoryClient inventory;

    @Test
    void repeatedRefusalReleasesStockOnce(@Autowired OrderRepository orders, @Autowired OrderService service) {
        String id = UUID.randomUUID().toString();
        orders.insert(new Order(id, "u1", new Customer("Client", "Rue", "Casa"),
                List.of(new OrderItem(1L, "Article", 10, 2)), 20,
                OrderStatus.PENDING_PAYMENT, Instant.now().toString()));
        assertEquals(OrderStatus.CANCELLED, service.paymentFailed(id).status());
        assertEquals(OrderStatus.CANCELLED, service.paymentFailed(id).status());
        verify(inventory).release(anyList());
    }

    @Test
    void tracksEveryCommittedTransition(@Autowired OrderRepository orders, @Autowired JdbcClient jdbc) {
        String id = UUID.randomUUID().toString();
        orders.insert(new Order(id, "u1", new Customer("Client", "Rue", "Casa"),
                List.of(new OrderItem(1L, "Article", 10, 2)), 20,
                OrderStatus.PENDING_PAYMENT, Instant.now().toString()));
        assertTrue(orders.updateStatus(id, OrderStatus.PENDING_PAYMENT, OrderStatus.PAID));
        assertFalse(orders.updateStatus(id, OrderStatus.PENDING_PAYMENT, OrderStatus.PAID));
        assertTrue(orders.updateStatus(id, OrderStatus.PAID, OrderStatus.SHIPPED));
        assertTrue(orders.updateStatus(id, OrderStatus.SHIPPED, OrderStatus.DELIVERED));
        assertEquals(OrderStatus.DELIVERED, orders.findById(id).orElseThrow().status());
        assertEquals(List.of("ORDER_CREATED1", "ORDER_PAID2", "ORDER_SHIPPED3", "ORDER_DELIVERED4"),
                jdbc.sql("""
                        SELECT (payload->>'eventType') || (payload->>'version')
                        FROM order_event_outbox WHERE order_id = :id ORDER BY seq
                        """).param("id", id).query(String.class).list());
    }
}
