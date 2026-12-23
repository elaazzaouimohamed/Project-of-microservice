package eco.tp1.order.controller;

import eco.tp1.order.dto.CreateOrderRequest;
import eco.tp1.order.dto.StatusUpdateRequest;
import eco.tp1.order.model.Order;
import eco.tp1.order.service.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @GetMapping
    public List<Order> list(@RequestParam(required = false) String userId) {
        return service.getOrders(userId);
    }

    @GetMapping("/{id}")
    public Order get(@PathVariable String id) {
        return service.getOrder(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Order create(@RequestBody CreateOrderRequest request) {
        return service.createOrder(request);
    }

    @PatchMapping("/{id}/status")
    public Order updateStatus(@PathVariable String id, @RequestBody StatusUpdateRequest request) {
        return service.updateStatus(id, request.status());
    }

    @PostMapping("/{id}/payment-failed")
    public Order paymentFailed(@PathVariable String id) {
        return service.paymentFailed(id);
    }

    @PostMapping("/{id}/cancel")
    public Order cancel(@PathVariable String id) {
        return service.cancelOrder(id);
    }
}
