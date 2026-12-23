package eco.tp1.order.dto;

import eco.tp1.order.model.Customer;

import java.util.List;

public record CreateOrderRequest(String userId, Customer customer, List<Line> items) {

    /** Only the product id and the quantity come from the client: name and price are read from Catalog. */
    public record Line(Long productId, Integer quantity) {
    }
}
