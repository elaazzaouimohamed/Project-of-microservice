package eco.tp1.order.dto;

/** Item sent to the Inventory service ({"productId":1,"quantity":2}). */
public record StockLine(long productId, int quantity) {
}
