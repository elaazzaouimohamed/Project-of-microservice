package eco.tp1.order.client;

import eco.tp1.order.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;
import java.util.Optional;

/** Shipping (port 8086): refuses the cancellation of an order that has already left, and cancels pending shipments. */
@Component
public class ShippingClient {

    public record Shipment(String id, String status) {
    }

    private final RestClient client;

    public ShippingClient(@Value("${services.shipping.url}") String url,
                          @Value("${services.timeout-ms}") long timeoutMs) {
        this.client = ServiceClientSupport.build(url, timeoutMs);
    }

    /** Shipment of an order, or empty when none exists yet (GET /api/shipments/order/{orderId}). */
    public Optional<Shipment> getShipment(String orderId) {
        try {
            Map<?, ?> body = client.get()
                    .uri("/api/shipments/order/{orderId}", orderId)
                    .headers(h -> {
                        String auth = ServiceClientSupport.currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .retrieve()
                    .body(Map.class);
            if (body == null || body.get("status") == null) {
                return Optional.empty();
            }
            String id = body.get("id") == null ? null : String.valueOf(body.get("id"));
            return Optional.of(new Shipment(id, String.valueOf(body.get("status"))));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw ApiException.unavailable("Shipping service is unavailable.");
        }
    }

    /** PATCH /api/shipments/{id}/status with CANCELLED (a shipment still in PREPARING follows its cancelled order). */
    public void cancelShipment(String shipmentId) {
        try {
            client.patch()
                    .uri("/api/shipments/{id}/status", shipmentId)
                    .headers(h -> {
                        String auth = ServiceClientSupport.currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .body(Map.of("status", "CANCELLED"))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw ApiException.unavailable("Shipping service could not cancel the shipment.");
        }
    }
}
