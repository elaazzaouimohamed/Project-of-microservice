package eco.tp1.shipping.service;

import eco.tp1.shipping.client.OrdersClient;
import eco.tp1.shipping.dto.CreateShipmentRequest;
import eco.tp1.shipping.dto.ShipmentRequestedMessage;
import eco.tp1.shipping.exception.ApiException;
import eco.tp1.shipping.model.Address;
import eco.tp1.shipping.model.Shipment;
import eco.tp1.shipping.model.ShipmentStatus;
import eco.tp1.shipping.repository.ShipmentEvents;
import eco.tp1.shipping.repository.ShipmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class ShipmentService {

    private static final DateTimeFormatter ISO_MILLIS_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    public record CreationResult(Shipment shipment, boolean created) {
    }

    private final ShipmentRepository repository;
    private final OrdersClient orders;
    private final Optional<ShipmentEvents> events;

    public ShipmentService(ShipmentRepository repository,
                           OrdersClient orders,
                           Optional<ShipmentEvents> events) {
        this.repository = repository;
        this.orders = orders;
        this.events = events;
    }

    public List<Shipment> getShipments() {
        return repository.findAll();
    }

    public Shipment getByOrderId(String orderId) {
        if (isBlank(orderId)) {
            throw ApiException.badRequest("orderId is required.");
        }
        return repository.findByOrderId(orderId.trim())
                .orElseThrow(() -> ApiException.notFound("Shipment not found for order: " + orderId));
    }

    /**
     * Creates a PREPARING shipment for a PAID order (Section 8.3 & 15.7).
     * Idempotent: if a shipment already exists for the orderId, returns it with created=false (HTTP 200).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreationResult createShipment(CreateShipmentRequest request) {
        validateCreateRequest(request);
        String orderId = request.orderId().trim();

        Optional<Shipment> existing = repository.findByOrderId(orderId);
        if (existing.isPresent()) {
            return new CreationResult(existing.get(), false);
        }

        if (repository.lockOrder(orderId)) {
            throw ApiException.conflict("Shipment blocked by order cancellation.");
        }
        existing = repository.findByOrderId(orderId);
        if (existing.isPresent()) return new CreationResult(existing.get(), false);
        String orderStatus = orders.getOrderStatus(orderId);
        if (!"PAID".equals(orderStatus)) {
            throw ApiException.conflict("Order is not paid.");
        }

        Address normalized = new Address(
                request.address().name().trim(),
                request.address().address().trim(),
                request.address().city().trim());
        Shipment shipment = newShipment(orderId, normalized);

        repository.insert(shipment);
        events.ifPresent(ev -> ev.recordCreated(shipment));
        return new CreationResult(shipment, true);
    }

    /**
     * Handles a RabbitMQ ShipmentRequested message idempotently (Section 15.3 & 15.4).
     * Deduplicates by both messageId and orderId.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void createFromQueue(ShipmentRequestedMessage message) {
        if (message == null || isBlank(message.orderId())) {
            throw new IllegalArgumentException("orderId is required in ShipmentRequested message.");
        }
        if (!"ShipmentRequested".equals(message.type())) {
            throw new IllegalArgumentException("Unsupported message type: " + message.type());
        }

        if (isBlank(message.messageId()) || isBlank(message.address())) {
            throw new IllegalArgumentException("messageId and address are required in ShipmentRequested message.");
        }
        String messageId = message.messageId().trim();
        String orderId = message.orderId().trim();
        String now = nowIso();
        Address address = resolveAddress(message);
        try {
            validateLength("orderId", orderId, 64);
            validateLength("address.name", address.name(), 255);
            validateLength("address.address", address.address(), 255);
            validateLength("address.city", address.city(), 255);
            validateLength("messageId", messageId, 64);
        } catch (ApiException ex) {
            throw new IllegalArgumentException(ex.getMessage());
        }

        // Claim the message within the same transaction as the shipment and its event.
        if (!repository.markMessageProcessed(messageId, orderId, now)) {
            String processedOrder = repository.processedOrderId(messageId).orElseThrow();
            if (!processedOrder.equals(orderId)) {
                throw new IllegalArgumentException("messageId already belongs to another order.");
            }
            return;
        }

        if (repository.lockOrder(orderId) || repository.findByOrderId(orderId).isPresent()) return;
        Shipment shipment = newShipment(orderId, address);
        repository.insert(shipment);
        events.ifPresent(ev -> ev.recordCreated(shipment));
    }

    public record Cancellation(String orderId, String status) {}

    // A durable barrier handles cancellation before a delayed RabbitMQ delivery.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Cancellation cancelOrder(String value) {
        if (isBlank(value)) throw ApiException.badRequest("orderId is required.");
        String orderId = value.trim();
        validateLength("orderId", orderId, 64);
        repository.lockOrder(orderId);
        repository.findByOrderId(orderId).ifPresent(shipment -> {
            if (shipment.status() != ShipmentStatus.CANCELLED) updateStatus(shipment.id(), "CANCELLED");
        });
        repository.blockOrder(orderId);
        return new Cancellation(orderId, "CANCELLED");
    }

    /**
     * Advances a shipment status and synchronizes SHIPPED / DELIVERED back to Orders (Section 8.4).
     */
    @Transactional
    public Shipment updateStatus(String id, String statusValue) {
        if (isBlank(id)) {
            throw ApiException.badRequest("id is required.");
        }
        if (isBlank(statusValue)) {
            throw ApiException.badRequest("status is required.");
        }

        ShipmentStatus next;
        try {
            next = ShipmentStatus.valueOf(statusValue.trim());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Unknown status: " + statusValue);
        }

        Shipment current = repository.findByIdForUpdate(id.trim())
                .orElseThrow(() -> ApiException.notFound("Shipment not found."));

        if (!current.status().canTransitionTo(next)) {
            throw ApiException.conflict("Invalid shipment transition: " + current.status() + " → " + next);
        }

        String updatedAt = nowIso();
        if (!repository.updateStatus(current.id(), current.status(), next, updatedAt)) {
            throw ApiException.conflict("The shipment status was changed concurrently, please retry.");
        }

        Shipment updated = new Shipment(
                current.id(),
                current.orderId(),
                current.address(),
                current.trackingNumber(),
                next,
                current.createdAt(),
                updatedAt);

        events.ifPresent(ev -> ev.recordStatusChanged(updated));
        if (next == ShipmentStatus.SHIPPED || next == ShipmentStatus.DELIVERED) {
            orders.updateOrderStatus(current.orderId(), next.name());
        }
        return updated;
    }

    private static Shipment newShipment(String orderId, Address address) {
        String id = UUID.randomUUID().toString();
        String now = nowIso();
        String trackingNumber = "MSOA-" + id.replace("-", "").toUpperCase(java.util.Locale.ROOT);
        return new Shipment(id, orderId, address, trackingNumber, ShipmentStatus.PREPARING, now, now);
    }

    private static Address resolveAddress(ShipmentRequestedMessage message) {
        if (message.customer() != null
                && !isBlank(message.customer().name())
                && !isBlank(message.customer().address())
                && !isBlank(message.customer().city())) {
            return new Address(
                    message.customer().name().trim(),
                    message.customer().address().trim(),
                    message.customer().city().trim());
        }

        String rawAddress = isBlank(message.address()) ? "" : message.address().trim();
        if (rawAddress.isEmpty()) {
            throw new IllegalArgumentException("address or customer is required in ShipmentRequested message.");
        }

        String street = rawAddress;
        String city = "";
        int comma = rawAddress.lastIndexOf(',');
        if (comma >= 0) {
            street = rawAddress.substring(0, comma).trim();
            city = rawAddress.substring(comma + 1).trim();
        }
        String name = (message.customer() != null && !isBlank(message.customer().name()))
                ? message.customer().name().trim()
                : "Customer";
        if (message.customer() != null && !isBlank(message.customer().address())) {
            street = message.customer().address().trim();
        }
        if (message.customer() != null && !isBlank(message.customer().city())) {
            city = message.customer().city().trim();
        }
        if (street.isEmpty()) {
            street = rawAddress;
        }
        return new Address(name, street, city);
    }

    private static void validateCreateRequest(CreateShipmentRequest request) {
        if (request == null) {
            throw ApiException.badRequest("Request body is required.");
        }
        if (isBlank(request.orderId())) {
            throw ApiException.badRequest("orderId is required.");
        }
        Address addr = request.address();
        if (addr == null || isBlank(addr.name()) || isBlank(addr.address()) || isBlank(addr.city())) {
            throw ApiException.badRequest("address.name, address.address and address.city are required.");
        }
        validateLength("orderId", request.orderId(), 64);
        validateLength("address.name", addr.name(), 255);
        validateLength("address.address", addr.address(), 255);
        validateLength("address.city", addr.city(), 255);
    }

    private static void validateLength(String field, String value, int max) {
        String normalized = value.trim();
        if (normalized.codePointCount(0, normalized.length()) > max) {
            throw ApiException.badRequest(field + " must not exceed " + max + " characters.");
        }
    }

    private static String nowIso() {
        return ISO_MILLIS_UTC.format(Instant.now());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
