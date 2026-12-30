package ma.msoa.orders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import static ma.msoa.orders.OrderModels.*;

@Service
class OrderService {
    private final OrderStore store;
    private final OrderDependencies dependencies;
    private final TransactionTemplate transaction;
    private final StockSaga stock;

    OrderService(OrderStore store, OrderDependencies dependencies,
                 TransactionTemplate transaction, StockSaga stock) {
        this.store = store;
        this.dependencies = dependencies;
        this.transaction = transaction;
        this.stock = stock;
    }

    Order find(String id) {
        return transaction.execute(ignored -> store.find(id, false));
    }

    List<Order> list(String userId) {
        return transaction.execute(ignored -> store.list(userId));
    }

    Order create(CreateRequest request, String auth) {
        var quantities = new LinkedHashMap<Integer, Integer>();
        try {
            request.items().forEach(item -> quantities.merge(item.productId(), item.quantity(), Math::addExact));
        } catch (ArithmeticException overflow) {
            throw new ApiError(400, "Item quantity is too large.");
        }
        var requested = quantities.entrySet().stream()
                .map(line -> new ItemRequest(line.getKey(), line.getValue())).toList();
        List<Item> items = requested.stream().map(line -> dependencies.product(line, auth)).toList();
        requested.forEach(item -> dependencies.check(item, auth));
        BigDecimal total = items.stream().map(item -> item.price().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String id = UUID.randomUUID().toString();
        var order = new Order(id, request.userId(), request.customer(), items, total,
                Status.PENDING_PAYMENT, Instant.now().truncatedTo(ChronoUnit.MICROS));
        stock.execute(id, "reserve", items, auth);
        try {
            return transaction.execute(ignored -> {
                store.insert(order);
                return order;
            });
        } catch (RuntimeException failure) {
            try {
                return find(id);
            } catch (ApiError missing) {
                // The transaction did not persist an order, so its stock can be released.
            } catch (RuntimeException uncertain) {
                failure.addSuppressed(uncertain);
                LoggerFactory.getLogger(OrderService.class).error("Order commit requires reconciliation: {}", id, failure);
                throw failure;
            }
            try {
                stock.execute(id, "release", items, auth);
            } catch (RuntimeException compensation) {
                LoggerFactory.getLogger(OrderService.class).error("Stock compensation failed for order {}", id, compensation);
                failure.addSuppressed(compensation);
            }
            throw failure;
        }
    }

    Order update(String id, Status target, Authentication caller, String auth, boolean paymentFailed) {
        return transaction.execute(ignored -> {
            Order order = store.find(id, true);
            switch (target) {
                case PAID -> requireRole(caller, "PAYMENTS");
                case SHIPPED, DELIVERED -> requireRole(caller, "SHIPPING");
                case CANCELLED -> {
                    if (paymentFailed) {
                        requireRole(caller, "PAYMENTS");
                        if (order.status() == Status.CANCELLED) {
                            return order;
                        }
                    } else {
                        requireOwner(order.userId(), caller, false);
                    }
                }
                case PENDING_PAYMENT -> requireOwner(order.userId(), caller, false);
            }
            if (!canTransition(order.status(), target)
                    || (paymentFailed && order.status() != Status.PENDING_PAYMENT)) {
                String message = target == Status.CANCELLED
                        ? "This order cannot be cancelled (status: " + order.status() + ")."
                        : "Invalid transition: " + order.status() + " → " + target;
                throw new ApiError(409, message);
            }
            if (target == Status.CANCELLED) {
                if (order.status() == Status.PAID) {
                    dependencies.cancelShipment(id, auth);
                }
                stock.execute(id, "release", order.items(), auth);
            }
            return store.transition(order, target, paymentFailed);
        });
    }

    static void requireOwner(String userId, Authentication caller, boolean serviceRead) {
        if (!userId.equals(caller.getName()) && !hasRole(caller, "ADMIN")
                && !(serviceRead && (hasRole(caller, "PAYMENTS") || hasRole(caller, "SHIPPING")))) {
            throw new ApiError(403, "Access denied.");
        }
    }

    private static void requireRole(Authentication caller, String role) {
        if (!hasRole(caller, role)) {
            throw new ApiError(403, "Access denied.");
        }
    }

    private static boolean hasRole(Authentication caller, String role) {
        return caller.getAuthorities().stream().anyMatch(value -> value.getAuthority().equals("ROLE_" + role));
    }

    private boolean canTransition(Status from, Status to) {
        return switch (from) {
            case PENDING_PAYMENT -> to == Status.PAID || to == Status.CANCELLED;
            case PAID -> to == Status.SHIPPED || to == Status.CANCELLED;
            case SHIPPED -> to == Status.DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
    }
}
