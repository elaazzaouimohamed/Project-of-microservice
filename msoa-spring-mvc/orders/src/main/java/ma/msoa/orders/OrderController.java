package ma.msoa.orders;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static ma.msoa.orders.OrderModels.*;

@RestController
@RequestMapping("/api/orders")
class OrderController {
    private final OrderService service;

    OrderController(OrderService service) {
        this.service = service;
    }

    @GetMapping
    List<Order> list(@RequestParam(required = false) String userId, Authentication caller) {
        if (userId == null || userId.isBlank()) {
            throw new ApiError(400, "userId is required.");
        }
        OrderService.requireOwner(userId, caller, false);
        return service.list(userId);
    }

    @GetMapping("/{id}")
    Order read(@PathVariable String id, Authentication caller) {
        Order order = service.find(id);
        OrderService.requireOwner(order.userId(), caller, true);
        return order;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Order create(@Valid @RequestBody CreateRequest request, Authentication caller,
                 @RequestHeader("Authorization") String authorization) {
        if (!request.userId().equals(caller.getName())) {
            throw new ApiError(403, "Access denied.");
        }
        return service.create(request, authorization);
    }

    @PatchMapping("/{id}/status")
    Order update(@PathVariable String id, @Valid @RequestBody StatusRequest request,
                 Authentication caller, @RequestHeader("Authorization") String authorization) {
        Status status;
        try {
            status = Status.valueOf(request.status());
        } catch (IllegalArgumentException error) {
            throw new ApiError(400, "Unknown status: " + request.status());
        }
        return service.update(id, status, caller, authorization, false);
    }

    @PostMapping("/{id}/cancel")
    Order cancel(@PathVariable String id, Authentication caller,
                 @RequestHeader("Authorization") String authorization) {
        return service.update(id, Status.CANCELLED, caller, authorization, false);
    }

    @PostMapping("/{id}/payment-failed")
    Order paymentFailed(@PathVariable String id, Authentication caller,
                        @RequestHeader("Authorization") String authorization) {
        return service.update(id, Status.CANCELLED, caller, authorization, true);
    }
}
