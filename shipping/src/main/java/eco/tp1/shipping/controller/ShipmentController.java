package eco.tp1.shipping.controller;

import eco.tp1.shipping.dto.CreateShipmentRequest;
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

@RestController
@RequestMapping("/api/shipments")
public class ShipmentController {

    private final ShipmentService service;

    public ShipmentController(ShipmentService service) {
        this.service = service;
    }

    @GetMapping
    public List<Shipment> list() {
        return service.getShipments();
    }

    @GetMapping("/order/{orderId}")
    public Shipment getByOrder(@PathVariable String orderId) {
        return service.getByOrderId(orderId);
    }

    @PostMapping
    public ResponseEntity<Shipment> create(@RequestBody CreateShipmentRequest request) {
        ShipmentService.CreationResult result = service.createShipment(request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.shipment());
    }

    @PatchMapping("/{id}/status")
    public Shipment updateStatus(@PathVariable String id, @RequestBody StatusUpdateRequest request) {
        return service.updateStatus(id, request == null ? null : request.status());
    }
}
