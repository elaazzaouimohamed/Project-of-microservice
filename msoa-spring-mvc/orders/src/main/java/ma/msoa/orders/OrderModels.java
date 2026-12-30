package ma.msoa.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

final class OrderModels {
    private OrderModels() {}

    enum Status { PENDING_PAYMENT, PAID, SHIPPED, DELIVERED, CANCELLED }
    record Customer(@NotBlank String name, @NotBlank String address, @NotBlank String city) {}
    record ItemRequest(@NotNull Integer productId, @NotNull @Positive Integer quantity) {}
    record CreateRequest(@NotBlank String userId, @NotNull @Valid Customer customer,
                         @NotEmpty List<@NotNull @Valid ItemRequest> items) {}
    record StatusRequest(@NotBlank String status) {}
    record Item(int productId, String name, BigDecimal price, int quantity) {}
    record Order(String id, String userId, Customer customer, List<Item> items,
                 BigDecimal total, Status status, Instant createdAt) {}
}
