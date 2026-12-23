package eco.tp1.order.service;

import eco.tp1.order.client.CatalogClient;
import eco.tp1.order.client.InventoryClient;
import eco.tp1.order.client.InventoryAvailability;
import org.springframework.transaction.annotation.Transactional;
import eco.tp1.order.client.ShippingClient;
import eco.tp1.order.dto.CreateOrderRequest;
import eco.tp1.order.dto.StockLine;
import eco.tp1.order.exception.ApiException;
import eco.tp1.order.model.Customer;
import eco.tp1.order.model.Order;
import eco.tp1.order.model.OrderItem;
import eco.tp1.order.model.OrderStatus;
import eco.tp1.order.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    /** A PAID order can still be cancelled while its shipment has not left the warehouse. */
    private static final Set<String> CANCELLABLE_SHIPMENT_STATES = Set.of("PREPARING", "CANCELLED");

    private final OrderRepository repository;
    private final CatalogClient catalog;
    private final InventoryClient inventory;
    private final ShippingClient shipping;
    private final Optional<InventoryAvailability> availability;

    public OrderService(OrderRepository repository, CatalogClient catalog,
                        InventoryClient inventory, ShippingClient shipping, Optional<InventoryAvailability> availability) {
        this.availability = availability;
        this.repository = repository;
        this.catalog = catalog;
        this.inventory = inventory;
        this.shipping = shipping;
    }

    public List<Order> getOrders(String userId) {
        if (userId == null || userId.isBlank()) {
            throw ApiException.badRequest("userId is required.");
        }
        return repository.findByUserId(userId);
    }

    public Order getOrder(String id) {
        return repository.findById(id)
                .orElseThrow(() -> ApiException.notFound("Order not found: " + id));
    }

    /**
     * 1. validate the request, 2. read names and prices from Catalog (never from the client),
     * 3. reserve the stock atomically in Inventory, 4. persist the order as PENDING_PAYMENT.
     * If persistence fails after the reservation, the stock is released (compensation).
     */
    public Order createOrder(CreateOrderRequest request) {
        validate(request);

        // Merge duplicated products so that Inventory receives one line per product.
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (CreateOrderRequest.Line line : request.items()) {
            quantities.merge(line.productId(), line.quantity(), Integer::sum);
        }

        List<OrderItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {
            CatalogClient.Product product = catalog.getProduct(entry.getKey());
            items.add(new OrderItem(product.id(), product.name(), product.price(), entry.getValue()));
            total = total.add(BigDecimal.valueOf(product.price()).multiply(BigDecimal.valueOf(entry.getValue())));
        }

        List<StockLine> stockLines = toStockLines(items);
        availability.ifPresent(client -> stockLines.forEach(client::check));
        inventory.reserve(stockLines);

        Customer customer = request.customer();
        Order order = new Order(
                UUID.randomUUID().toString(),
                request.userId().trim(),
                new Customer(customer.name().trim(), customer.address().trim(), customer.city().trim()),
                List.copyOf(items),
                total.doubleValue(),
                OrderStatus.PENDING_PAYMENT,
                Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());

        try {
            repository.insert(order);
        } catch (RuntimeException e) {
            log.error("Order persistence failed, releasing reserved stock", e);
            try {
                inventory.release(stockLines);
            } catch (RuntimeException releaseError) {
                log.error("Compensation failed: stock for {} must be released manually", stockLines, releaseError);
            }
            throw e;
        }
        return order;
    }

    /** PATCH /api/orders/{id}/status (used by Payments -> PAID, Shipping -> SHIPPED / DELIVERED). */
    @Transactional
    public Order updateStatus(String id, String statusValue) {
        if (statusValue == null || statusValue.isBlank()) {
            throw ApiException.badRequest("status is required.");
        }
        OrderStatus next;
        try {
            // The contract lists exactly five upper-case statuses.
            next = OrderStatus.valueOf(statusValue.trim());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Unknown status: " + statusValue);
        }

        // A cancellation, whatever the route, must go through the checks and release the stock.
        if (next == OrderStatus.CANCELLED) {
            return cancelOrder(id);
        }

        Order order = getOrder(id);
        if (!order.status().canTransitionTo(next)) {
            throw ApiException.conflict("Invalid transition: " + order.status() + " → " + next);
        }
        if (!repository.updateStatus(id, order.status(), next)) {
            throw ApiException.conflict("The order status was changed concurrently, please retry.");
        }
        return getOrder(id);
    }

    /** Only a definitive refusal can compensate a pending payment. */
    @Transactional
    public Order paymentFailed(String id) {
        Order order = getOrder(id);
        if (order.status() == OrderStatus.CANCELLED) {
            return order;
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT) {
            throw ApiException.conflict("Payment is no longer pending.");
        }
        return cancel(order);
    }

    /**
     * Cancellation is allowed from PENDING_PAYMENT or PAID, and only if the shipment (if any) has not left.
     * The status is switched first (compare-and-set) so that a double cancellation cannot release twice;
     * if the stock release fails, the previous status is restored.
     */
    @Transactional
    public Order cancelOrder(String id) {
        return cancel(getOrder(id));
    }

    private Order cancel(Order order) {
        String id = order.id();
        OrderStatus previous = order.status();

        if (!previous.isCancellable()) {
            throw ApiException.conflict("This order cannot be cancelled (status: " + previous + ").");
        }

        // A shipment can only exist once the order is paid.
        Optional<ShippingClient.Shipment> shipment = Optional.empty();
        if (previous == OrderStatus.PAID) {
            shipment = shipping.getShipment(id);
            shipment.ifPresent(s -> {
                if (!CANCELLABLE_SHIPMENT_STATES.contains(s.status())) {
                    throw ApiException.conflict("Cannot cancel an order that has already been shipped.");
                }
            });
        }

        if (!repository.updateStatus(id, previous, OrderStatus.CANCELLED)) {
            throw ApiException.conflict("The order status was changed concurrently, please retry.");
        }

        inventory.release(toStockLines(order.items()));

        // Keep Shipping consistent: a shipment still in PREPARING follows its cancelled order (best effort).
        shipment.filter(s -> "PREPARING".equals(s.status()) && s.id() != null).ifPresent(s -> {
            try {
                shipping.cancelShipment(s.id());
            } catch (RuntimeException e) {
                log.warn("Order {} cancelled but shipment {} could not be cancelled: {}", id, s.id(), e.getMessage());
            }
        });
        return getOrder(id);
    }

    private static List<StockLine> toStockLines(List<OrderItem> items) {
        return items.stream().map(i -> new StockLine(i.productId(), i.quantity())).toList();
    }

    private static void validate(CreateOrderRequest request) {
        if (request == null) {
            throw ApiException.badRequest("Request body is required.");
        }
        if (isBlank(request.userId())) {
            throw ApiException.badRequest("userId is required.");
        }
        Customer c = request.customer();
        if (c == null || isBlank(c.name()) || isBlank(c.address()) || isBlank(c.city())) {
            throw ApiException.badRequest("customer.name, customer.address and customer.city are required.");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw ApiException.badRequest("An order must contain at least one item.");
        }
        for (CreateOrderRequest.Line line : request.items()) {
            if (line == null || line.productId() == null) {
                throw ApiException.badRequest("Each item needs a productId.");
            }
            if (line.quantity() == null || line.quantity() <= 0) {
                throw ApiException.badRequest("Each item needs a quantity greater than 0.");
            }
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
