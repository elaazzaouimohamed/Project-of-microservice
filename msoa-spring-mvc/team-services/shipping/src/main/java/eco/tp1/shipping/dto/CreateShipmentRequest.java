package eco.tp1.shipping.dto;

import eco.tp1.shipping.model.Address;

public record CreateShipmentRequest(String orderId, Address address) {
}
