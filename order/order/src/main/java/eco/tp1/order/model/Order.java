package eco.tp1.order.model;

import java.util.List;

public record Order(
        String id,
        String userId,
        Customer customer,
        List<OrderItem> items,
        double total,
        OrderStatus status,
        String createdAt) {
}
