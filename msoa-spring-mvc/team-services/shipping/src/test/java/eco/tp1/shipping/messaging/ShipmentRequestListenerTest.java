package eco.tp1.shipping.messaging;

import com.rabbitmq.client.Channel;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.service.ShipmentService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.inOrder;

class ShipmentRequestListenerTest {

    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ShipmentRequestListener listener = new ShipmentRequestListener(shipmentService, objectMapper);

    @Test
    void validMessageIsAckedAfterProcessing() throws Exception {
        Channel channel = mock(Channel.class);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(7L);
        String json = """
                {"messageId":"m-1","type":"ShipmentRequested","orderId":"o-1","address":"1 rue Test, Rabat"}
                """;

        listener.onMessage(new Message(json.getBytes(StandardCharsets.UTF_8), props), channel);

        var ordered = inOrder(shipmentService, channel);
        ordered.verify(shipmentService).createFromQueue(any(ShipmentRequestedMessage.class));
        ordered.verify(channel).basicAck(7L, false);
    }

    @Test
    void invalidJsonIsRejectedWithoutRequeue() throws Exception {
        Channel channel = mock(Channel.class);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(8L);

        listener.onMessage(new Message("{not-json".getBytes(StandardCharsets.UTF_8), props), channel);

        verify(shipmentService, never()).createFromQueue(any());
        verify(channel).basicNack(8L, false, false);
    }

    @Test
    void transientFailureRequeuesMessage() throws Exception {
        Channel channel = mock(Channel.class);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(9L);
        String json = """
                {"messageId":"m-2","type":"ShipmentRequested","orderId":"o-2","address":"1 rue Test"}
                """;
        doThrow(new RuntimeException("DB down")).when(shipmentService).createFromQueue(any());

        listener.onMessage(new Message(json.getBytes(StandardCharsets.UTF_8), props), channel);

        verify(channel).basicNack(9L, false, true);
        verify(channel, never()).basicAck(9L, false);
    }

    @Test
    void invalidBusinessPayloadIsRejectedWithoutAck() throws Exception {
        Channel channel = mock(Channel.class);
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(10L);
        doThrow(new IllegalArgumentException("messageId is required"))
                .when(shipmentService).createFromQueue(any());
        listener.onMessage(new Message("{}".getBytes(StandardCharsets.UTF_8), props), channel);
        verify(channel).basicNack(10L, false, false);
        verify(channel, never()).basicAck(10L, false);
    }
}
