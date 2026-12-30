package eco.tp1.shipping.client;

import eco.tp1.shipping.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.ResourceAccessException;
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
    private final OrdersServiceCredentials credentials;

    public OrdersClient(@Value("${services.orders.url}") String url,
                        @Value("${services.timeout-ms}") long timeoutMs) {
        this(url, timeoutMs, null, false);
    }

    public OrdersClient(String url, long timeoutMs, SslBundles bundles, boolean mtls) {
        this(url, timeoutMs, bundles, mtls, null);
    }

    @Autowired
    public OrdersClient(@Value("${services.orders.url}") String url,
                        @Value("${services.timeout-ms}") long timeoutMs, SslBundles bundles,
                        @Value("${shipping.mtls:false}") boolean mtls, OrdersServiceCredentials credentials) {
        this.credentials = credentials;
        HttpClient.Builder builder = HttpClient.newBuilder();
        if (mtls) {
            if (!url.startsWith("https://")) throw new IllegalStateException("mTLS requires HTTPS for Orders");
            builder.sslContext(bundles.getBundle("orders").createSslContext());
        }
        HttpClient httpClient = builder
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /** Reads the order status from Orders (GET /api/orders/{id}). */
    public String getOrderStatus(String orderId) {
        return (String) readOrder(orderId).get("status");
    }

    public boolean belongsTo(String orderId, String subject) {
        return subject.equals(readOrder(orderId).get("userId"));
    }

    private Map<?, ?> readOrder(String orderId) {
        try {
            Map<?, ?> body = client.get()
                    .uri("/api/orders/{id}", orderId)
                    .headers(h -> {
                        String auth = currentAuthorization();
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .retrieve()
                    .body(Map.class);
            if (body == null || !(body.get("status") instanceof String status)
                    || !java.util.Set.of("PENDING_PAYMENT", "PAID", "SHIPPED", "DELIVERED", "CANCELLED").contains(status)) {
                throw ApiException.badGateway("Invalid response from Orders service.");
            }
            return body;
        } catch (HttpClientErrorException.Forbidden e) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied.");
        } catch (HttpClientErrorException.NotFound e) {
            throw ApiException.notFound("Order not found: " + orderId);
        } catch (HttpStatusCodeException e) {
            throw ApiException.badGateway("Orders service error: " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw ApiException.unavailable("Orders service is unavailable.");
        } catch (RestClientException e) {
            throw ApiException.badGateway("Invalid response from Orders service.");
        }
    }

    /** Synchronizes order status to SHIPPED or DELIVERED (PATCH /api/orders/{id}/status). */
    public void updateOrderStatus(String orderId, String status) {
        try {
            client.patch()
                    .uri("/api/orders/{id}/status", orderId)
                    .headers(h -> {
                        String auth = credentials == null ? currentAuthorization()
                                : credentials.authorization(currentAuthorization());
                        if (auth != null) h.set("Authorization", auth);
                    })
                    .body(Map.of("status", status))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpStatusCodeException e) {
            throw ApiException.badGateway("Orders service rejected status update: " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw ApiException.unavailable("Orders service is unavailable.");
        } catch (RestClientException e) {
            throw ApiException.badGateway("Invalid response from Orders service.");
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
