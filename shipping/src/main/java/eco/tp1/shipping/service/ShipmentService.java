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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    @Transactional
    public CreationResult createShipment(CreateShipmentRequest request) {
        validateCreateRequest(request);
        String orderId = request.orderId().trim();

        Optional<Shipment> existing = repository.findByOrderId(orderId);
        if (existing.isPresent()) {
            return new CreationResult(existing.get(), false);
        }

        String orderStatus = orders.getOrderStatus(orderId);
        if (!"PAID".equals(orderStatus)) {
            throw ApiException.conflict("Order is not paid.");
        }

        Address normalized = new Address(
                request.address().name().trim(),
                request.address().address().trim(),
                request.address().city().trim());
        Shipment shipment = newShipment(orderId, normalized);

        try {
            repository.insert(shipment);
        } catch (DuplicateKeyException e) {
            Shipment concurrent = repository.findByOrderId(orderId)
                    .orElseThrow(() -> e);
            return new CreationResult(concurrent, false);
        }

        events.ifPresent(ev -> ev.recordCreated(shipment));
        return new CreationResult(shipment, true);
    }

    /**
     * Handles a RabbitMQ ShipmentRequested message idempotently (Section 15.3 & 15.4).
     * Deduplicates by both messageId and orderId.
     */
    @Transactional
    public void createFromQueue(ShipmentRequestedMessage message) {
        if (message == null || isBlank(message.orderId())) {
            throw new IllegalArgumentException("orderId is required in ShipmentRequested message.");
        }
        if (!"ShipmentRequested".equals(message.type())) {
            throw new IllegalArgumentException("Unsupported message type: " + message.type());
        }

        String messageId = isBlank(message.messageId()) ? null : message.messageId().trim();
        String orderId = message.orderId().trim();
        String now = nowIso();

        if (messageId != null && repository.isMessageProcessed(messageId)) {
            return;
        }

        Optional<Shipment> existing = repository.findByOrderId(orderId);
        if (existing.isPresent()) {
            if (messageId != null) {
                repository.markMessageProcessed(messageId, orderId, now);
            }
            return;
        }

        Address address = resolveAddress(message);
        Shipment shipment = newShipment(orderId, address);

        boolean inserted = false;
        try {
            repository.insert(shipment);
            inserted = true;
        } catch (DuplicateKeyException ignored) {
            // Another worker or REST call already created the shipment for this orderId.
        }

        if (messageId != null) {
            repository.markMessageProcessed(messageId, orderId, now);
        }
        if (inserted) {
            events.ifPresent(ev -> ev.recordCreated(shipment));
        }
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

        Shipment current = repository.findById(id.trim())
                .orElseThrow(() -> ApiException.notFound("Shipment not found."));

        if (!current.status().canTransitionTo(next)) {
            throw ApiException.conflict("Invalid shipment transition: " + current.status() + " → " + next);
        }

        if (next == ShipmentStatus.SHIPPED || next == ShipmentStatus.DELIVERED) {
            orders.updateOrderStatus(current.orderId(), next.name());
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
        return updated;
    }

    private static Shipment newShipment(String orderId, Address address) {
        String id = UUID.randomUUID().toString();
        String now = nowIso();
        String trackingNumber = "MSOA-" + id.substring(0, 8).toUpperCase();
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
    }

    private static String nowIso() {
        return ISO_MILLIS_UTC.format(Instant.now());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
