package eco.tp1.order.client;

import eco.tp1.order.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;

/** Catalog (port 8082): the only source of truth for product names and prices. */
@Component
public class CatalogClient {

    public record Product(long id, String name, double price) {
    }

    private final RestClient client;

    public CatalogClient(@Value("${services.catalog.url}") String url,
                         @Value("${services.timeout-ms}") long timeoutMs) {
        this.client = ServiceClientSupport.build(url, timeoutMs);
    }

    public Product getProduct(long productId) {
        try {
            Map<?, ?> body = client.get()
                    .uri("/products/{id}", productId)
                    .headers(h -> {
                        String auth = ServiceClientSupport.currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .retrieve()
                    .body(Map.class);
            if (body == null || !(body.get("price") instanceof Number price)) {
                throw ApiException.badRequest("Unknown product: " + productId);
            }
            return new Product(productId, String.valueOf(body.get("name")), price.doubleValue());
        } catch (HttpClientErrorException e) {
            throw ApiException.badRequest("Unknown product: " + productId);
        } catch (RestClientException e) {
            throw ApiException.unavailable("Catalog service is unavailable.");
        }
    }
}
