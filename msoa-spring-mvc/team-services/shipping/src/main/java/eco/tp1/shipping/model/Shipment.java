package eco.tp1.shipping.model;

public record Shipment(
        String id,
        String orderId,
        Address address,
        String trackingNumber,
        ShipmentStatus status,
        String createdAt,
        String updatedAt) {
}
