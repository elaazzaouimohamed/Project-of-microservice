package eco.tp1.shipping.messaging;

import com.rabbitmq.client.Channel;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.service.ShipmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Consumes ShipmentRequested messages from shipping_requests with manual acknowledgment (Section 15).
 */
@Component
@Profile("lab")
public class ShipmentRequestListener {

    private static final Logger log = LoggerFactory.getLogger(ShipmentRequestListener.class);

    private final ShipmentService shipmentService;
    private final ObjectMapper objectMapper;

    public ShipmentRequestListener(ShipmentService shipmentService, ObjectMapper objectMapper) {
        this.shipmentService = shipmentService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = "${shipping.rabbitmq.queue:shipping_requests}", ackMode = "MANUAL")
    public void onMessage(Message rawMessage, Channel channel) throws IOException {
        long deliveryTag = rawMessage.getMessageProperties().getDeliveryTag();
        String body = new String(rawMessage.getBody(), StandardCharsets.UTF_8);

        ShipmentRequestedMessage request;
        try {
            request = objectMapper.readValue(body, ShipmentRequestedMessage.class);
            shipmentService.createFromQueue(request);
            channel.basicAck(deliveryTag, false);
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("Rejecting invalid ShipmentRequested payload: {}", ex.getMessage());
            channel.basicNack(deliveryTag, false, false);
        } catch (RuntimeException ex) {
            log.error("Transient failure processing ShipmentRequested; requeuing message", ex);
            channel.basicNack(deliveryTag, false, true);
        }
    }
}
