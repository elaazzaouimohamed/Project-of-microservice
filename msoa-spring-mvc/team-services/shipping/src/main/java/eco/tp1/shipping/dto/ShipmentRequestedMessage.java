package eco.tp1.shipping.dto;

import eco.tp1.shipping.model.Address;

/** RabbitMQ payload consumed from the shipping_requests queue (Section 15.3). */
public record ShipmentRequestedMessage(
        String messageId,
        String type,
        String orderId,
        String address,
        Address customer) {
}
