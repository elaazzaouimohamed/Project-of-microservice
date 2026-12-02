package eco.tp1.order.client;

import eco.tp1.order.dto.StockLine;
import eco.tp1.order.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;

/** Inventory (port 8083): atomic reservation / release of stock. */
@Component
public class InventoryClient {

    private final RestClient client;

    public InventoryClient(@Value("${services.inventory.url}") String url,
                           @Value("${services.timeout-ms}") long timeoutMs) {
        this.client = ServiceClientSupport.build(url, timeoutMs);
    }

    /** Reserves all lines atomically; throws 409 when the stock is insufficient. */
    public void reserve(List<StockLine> lines) {
        try {
            Map<?, ?> body = post("/api/inventory/reserve", lines);
            if (body != null && Boolean.FALSE.equals(body.get("success"))) {
                throw ApiException.conflict("Insufficient stock.");
            }
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                throw ApiException.badRequest("Unknown product in inventory.");
            }
            throw ApiException.conflict("Insufficient stock.");
        } catch (RestClientException e) {
            throw ApiException.unavailable("Inventory service is unavailable.");
        }
    }

    /** Gives the stock back (order cancellation or compensation). */
    public void release(List<StockLine> lines) {
        try {
            Map<?, ?> body = post("/api/inventory/release", lines);
            if (body != null && Boolean.FALSE.equals(body.get("success"))) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Inventory could not release the stock.");
            }
        } catch (HttpClientErrorException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Inventory could not release the stock.");
        } catch (RestClientException e) {
            throw ApiException.unavailable("Inventory service is unavailable.");
        }
    }

    private Map<?, ?> post(String path, List<StockLine> lines) {
        return client.post()
                .uri(path)
                .headers(h -> {
                    String auth = ServiceClientSupport.currentAuthorization();
                    if (auth != null) h.set("Authorization", auth);
                })
                .body(Map.of("items", lines))
                .retrieve()
                .body(Map.class);
    }
}
