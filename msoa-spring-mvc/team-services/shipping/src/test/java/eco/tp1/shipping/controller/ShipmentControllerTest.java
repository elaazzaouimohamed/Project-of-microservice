package eco.tp1.shipping.controller;

import eco.tp1.shipping.client.OrdersClient;
import eco.tp1.shipping.client.AuthClient;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.exception.ApiException;
import eco.tp1.shipping.model.Address;
import eco.tp1.shipping.service.ShipmentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShipmentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ShipmentService shipmentService;

    @MockitoBean
    private OrdersClient ordersClient;

    @MockitoBean
    private AuthClient authClient;

    @Test
    void listAndGetSeededShipment() throws Exception {
        mockMvc.perform(get("/api/shipments").header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.orderId=='order-demo-001')].status").value("DELIVERED"));

        mockMvc.perform(get("/api/shipments/order/order-demo-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingNumber").value("MSOA-DEMO0001"))
                .andExpect(jsonPath("$.address.city").value("Casablanca"));
        verify(authClient).requireUser("Bearer test-token");
    }

    @Test
    void listRequiresAuthentication() throws Exception {
        org.mockito.Mockito.doCallRealMethod().when(authClient).requireUser(null);
        mockMvc.perform(get("/api/shipments"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid or missing token."));
    }

    @Test
    void oversizedFieldsAndMalformedJsonReturn400() throws Exception {
        mockMvc.perform(post("/api/shipments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + "x".repeat(65)
                                + "\",\"address\":{\"name\":\"A\",\"address\":\"B\",\"city\":\"C\"}}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
        mockMvc.perform(post("/api/shipments").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void getMissingOrderReturns404WithContractErrorShape() throws Exception {
        mockMvc.perform(get("/api/shipments/order/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Shipment not found for order: does-not-exist"));
    }

    @Test
    void createShipmentIsIdempotentAndValidatesPaidOrder() throws Exception {
        when(ordersClient.getOrderStatus("ord-unpaid")).thenReturn("PENDING_PAYMENT");
        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"ord-unpaid","address":{"name":"A","address":"1 rue X","city":"Rabat"}}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Order is not paid."));

        when(ordersClient.getOrderStatus("ord-missing"))
                .thenThrow(ApiException.notFound("Order not found: ord-missing"));
        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"ord-missing","address":{"name":"A","address":"1 rue X","city":"Rabat"}}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        when(ordersClient.getOrderStatus("ord-paid-1")).thenReturn("PAID");
        String payload = """
                {
                  "orderId": "ord-paid-1",
                  "address": {
                    "name": "Demo Customer",
                    "address": "123 Main Street",
                    "city": "Casablanca"
                  }
                }
                """;

        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value("ord-paid-1"))
                .andExpect(jsonPath("$.status").value("PREPARING"))
                .andExpect(jsonPath("$.trackingNumber").isNotEmpty());

        // Second POST for same orderId returns 200 OK with existing shipment (Section 15.7).
        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value("ord-paid-1"))
                .andExpect(jsonPath("$.status").value("PREPARING"));

        verify(ordersClient, times(1)).getOrderStatus("ord-paid-1");
    }

    @Test
    void createValidationReturns400() throws Exception {
        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"","address":{"name":"A","address":"1 rue X","city":"Rabat"}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/shipments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"ord-bad","address":{"name":"A","address":"","city":"Rabat"}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void statusLifecycleAndOrdersSync() throws Exception {
        when(ordersClient.getOrderStatus("ord-flow-1")).thenReturn("PAID");
        var created = shipmentService.createShipment(new eco.tp1.shipping.dto.CreateShipmentRequest(
                "ord-flow-1", new Address("Hajar", "10 Bd Zerktouni", "Casablanca")));
        String id = created.shipment().id();

        // Invalid jump PREPARING -> DELIVERED returns 409.
        mockMvc.perform(patch("/api/shipments/" + id + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        // PREPARING -> SHIPPED calls Orders PATCH SHIPPED.
        mockMvc.perform(patch("/api/shipments/" + id + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SHIPPED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SHIPPED"));
        verify(ordersClient).updateOrderStatus("ord-flow-1", "SHIPPED");

        // SHIPPED -> IN_TRANSIT does not call Orders.
        mockMvc.perform(patch("/api/shipments/" + id + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_TRANSIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"));

        // IN_TRANSIT -> DELIVERED calls Orders PATCH DELIVERED.
        mockMvc.perform(patch("/api/shipments/" + id + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));
        verify(ordersClient).updateOrderStatus("ord-flow-1", "DELIVERED");
    }

    @Test
    void ordersUnavailableDuringStatusSyncReturns503AndDoesNotMutate() throws Exception {
        when(ordersClient.getOrderStatus("ord-down-1")).thenReturn("PAID");
        var created = shipmentService.createShipment(new eco.tp1.shipping.dto.CreateShipmentRequest(
                "ord-down-1", new Address("Hajar", "10 Bd", "Rabat")));
        String id = created.shipment().id();

        doThrow(ApiException.unavailable("Orders service is unavailable."))
                .when(ordersClient).updateOrderStatus("ord-down-1", "SHIPPED");

        mockMvc.perform(patch("/api/shipments/" + id + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SHIPPED\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));

        mockMvc.perform(get("/api/shipments/order/ord-down-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PREPARING"));
    }

    @Test
    void queueCreationIsIdempotentByMessageIdAndOrderId() throws Exception {
        shipmentService.createFromQueue(new ShipmentRequestedMessage(
                "msg-100", "ShipmentRequested", "ord-queue-1", "123 Main Street, Casablanca", null));
        shipmentService.createFromQueue(new ShipmentRequestedMessage(
                "msg-100", "ShipmentRequested", "ord-queue-1", "123 Main Street, Casablanca", null));
        shipmentService.createFromQueue(new ShipmentRequestedMessage(
                "msg-101", "ShipmentRequested", "ord-queue-1", "123 Main Street, Casablanca", null));

        mockMvc.perform(get("/api/shipments/order/ord-queue-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PREPARING"))
                .andExpect(jsonPath("$.address.address").value("123 Main Street"))
                .andExpect(jsonPath("$.address.city").value("Casablanca"));
    }
}
