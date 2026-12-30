package eco.tp1.shipping.controller;

import eco.tp1.shipping.dto.CreateShipmentRequest;
import eco.tp1.shipping.security.ShipmentAccess;
import eco.tp1.shipping.dto.StatusUpdateRequest;
import eco.tp1.shipping.model.Shipment;
import eco.tp1.shipping.service.ShipmentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@org.springframework.context.annotation.Profile("!dashboard")
@RestController
@RequestMapping("/api/shipments")
public class ShipmentController {

    private final ShipmentService service;
    private final ShipmentAccess access;

    public ShipmentController(ShipmentService service, ShipmentAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public List<Shipment> list() {
        access.requireList();
        return service.getShipments();
    }

    @GetMapping("/order/{orderId}")
    public Shipment getByOrder(@PathVariable String orderId) {
        access.requireOrder(orderId);
        return service.getByOrderId(orderId);
    }

    @PostMapping
    public ResponseEntity<Shipment> create(@RequestBody CreateShipmentRequest request) {
        access.requireOrder(request.orderId());
        ShipmentService.CreationResult result = service.createShipment(request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.shipment());
    }

    @PatchMapping("/{id}/status")
    public Shipment updateStatus(@PathVariable String id, @RequestBody StatusUpdateRequest request) {
        if ("CANCELLED".equals(request.status())) access.require("ADMIN", "SHIPPING", "ORDERS");
        else access.require("ADMIN", "SHIPPING");
        return service.updateStatus(id, request.status());
    }

    @PostMapping("/order/{orderId}/cancel")
    public ShipmentService.Cancellation cancel(@PathVariable String orderId) {
        access.requireCancellation();
        return service.cancelOrder(orderId);
    }
}
