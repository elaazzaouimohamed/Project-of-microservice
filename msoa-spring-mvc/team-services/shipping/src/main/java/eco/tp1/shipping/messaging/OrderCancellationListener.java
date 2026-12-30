package eco.tp1.shipping.messaging;

import eco.tp1.shipping.exception.ApiException;
import eco.tp1.shipping.service.ShipmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("lab")
public class OrderCancellationListener {
    private static final Logger log = LoggerFactory.getLogger(OrderCancellationListener.class);
    private final ShipmentService service;
    private final ObjectMapper mapper;

    public OrderCancellationListener(ShipmentService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @KafkaListener(topics = "${shipping.orders.topic:orders}", groupId = "${shipping.orders.group:shipping-cancellations}")
    public void receive(String json) {
        var event = mapper.readTree(json);
        String type = event.path("type").asString("");
        if (!"OrderCancelled".equals(type) && !"ORDER_CANCELLED".equals(event.path("eventType").asString(""))) return;
        String orderId = event.path("orderId").asString("");
        try {
            service.cancelOrder(orderId);
        } catch (ApiException e) {
            if (e.getStatus() != HttpStatus.CONFLICT) throw e;
            // The synchronous compensation endpoint returns 409 for the same situation.
            log.error("Cancellation after dispatch for order {}: a return is required", orderId);
        }
    }
}
