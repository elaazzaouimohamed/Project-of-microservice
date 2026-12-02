package eco.tp1.order.model;

public record OrderItem(long productId, String name, double price, int quantity) {
}
