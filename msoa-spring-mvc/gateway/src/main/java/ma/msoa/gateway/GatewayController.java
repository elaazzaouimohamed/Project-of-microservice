package ma.msoa.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class GatewayController {
    private static final Map<String, String> ROUTES = Map.of(
            "/api/auth", "auth", "/products", "catalog", "/api/inventory", "inventory",
            "/api/orders", "orders", "/api/payments", "payments", "/api/shipments", "shipping",
            "/api/dashboard", "dashboard", "/api/analytics", "dashboard");
    private static final Map<String, Integer> PORTS = Map.of("auth", 8081, "catalog", 8082,
            "inventory", 8083, "orders", 8084, "payments", 8085, "shipping", 8086, "dashboard", 8087);
    private final Environment environment;
    private final HttpClient client;

    GatewayController(Environment environment, SslBundles ssl,
                      @Value("${services.tls-bundle:}") String bundle) {
        this.environment = environment;
        var builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3));
        if (!bundle.isBlank()) {
            builder.sslContext(ssl.getBundle(bundle).createSslContext());
        }
        client = builder.build();
    }

    @RequestMapping({"/products", "/products/**", "/api/**"})
    ResponseEntity<?> forward(HttpServletRequest request, @RequestBody(required = false) byte[] body) {
        String path = request.getRequestURI();
        var route = ROUTES.entrySet().stream()
                .filter(entry -> path.equals(entry.getKey()) || path.startsWith(entry.getKey() + "/"))
                .findFirst();
        if (route.isEmpty()) {
            return error(404, "Route not found.");
        }
        String service = route.get().getValue();
        String base = environment.getProperty("services." + service + ".url",
                "http://localhost:" + PORTS.get(service));
        String query = request.getQueryString();
        try {
            var outgoing = HttpRequest.newBuilder(URI.create(base + path + (query == null ? "" : "?" + query)))
                    .timeout(Duration.ofSeconds(25))
                    .method(request.getMethod(), body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofByteArray(body));
            for (String header : List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key")) {
                String value = request.getHeader(header);
                if (value != null) {
                    outgoing.header(header, value);
                }
            }
            var upstream = client.send(outgoing.build(), HttpResponse.BodyHandlers.ofByteArray());
            var headers = new HttpHeaders();
            for (String header : List.of("Content-Type", "Location", "WWW-Authenticate", "Cache-Control", "ETag")) {
                upstream.headers().allValues(header).forEach(value -> headers.add(header, value));
            }
            return ResponseEntity.status(upstream.statusCode()).headers(headers).body(upstream.body());
        } catch (IllegalArgumentException failure) {
            return error(400, "Invalid request URI.");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return error(503, "Upstream service is unavailable.");
        } catch (IOException failure) {
            return error(503, "Upstream service is unavailable.");
        }
    }

    private ResponseEntity<Map<String, Object>> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message, "status", status));
    }
}
