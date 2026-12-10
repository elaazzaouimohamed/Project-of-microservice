package eco.tp1.shipping.client;

import eco.tp1.shipping.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** Orders REST client (port 8084): verifies PAID state on creation and syncs SHIPPED / DELIVERED transitions. */
@Component
public class OrdersClient {

    private final RestClient client;

    public OrdersClient(@Value("${services.orders.url}") String url,
                        @Value("${services.timeout-ms}") long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /** Reads the order status from Orders (GET /api/orders/{id}). */
    public String getOrderStatus(String orderId) {
        try {
            Map<?, ?> body = client.get()
                    .uri("/api/orders/{id}", orderId)
                    .headers(h -> {
                        String auth = currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .retrieve()
                    .body(Map.class);
            if (body == null || body.get("status") == null) {
                throw ApiException.badGateway("Invalid response from Orders service.");
            }
            return String.valueOf(body.get("status"));
        } catch (HttpClientErrorException.NotFound e) {
            throw ApiException.notFound("Order not found: " + orderId);
        } catch (HttpStatusCodeException e) {
            throw ApiException.badGateway("Orders service error: " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw ApiException.unavailable("Orders service is unavailable.");
        }
    }

    /** Synchronizes order status to SHIPPED or DELIVERED (PATCH /api/orders/{id}/status). */
    public void updateOrderStatus(String orderId, String status) {
        try {
            client.patch()
                    .uri("/api/orders/{id}/status", orderId)
                    .headers(h -> {
                        String auth = currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .body(Map.of("status", status))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpStatusCodeException e) {
            throw ApiException.badGateway("Orders service rejected status update: " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw ApiException.unavailable("Orders service is unavailable.");
        }
    }

    private static String currentAuthorization() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servlet) {
            return servlet.getRequest().getHeader("Authorization");
        }
        return null;
    }
}
