package ma.msoa.orders;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import ma.msoa.inventory.AvailabilityRequest;
import ma.msoa.inventory.InventoryServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.*;
import static ma.msoa.orders.OrderModels.*;

@Configuration(proxyBeanMethods = false)
class OrderDependencies {
    private final RestClient catalog;
    private final RestClient inventory;
    private final RestClient shipping;
    private final ManagedChannel channel;

    OrderDependencies(@Value("${services.catalog.url:http://localhost:8082}") String catalogUrl,
                      @Value("${services.inventory.url:http://localhost:8083}") String inventoryUrl,
                      @Value("${services.shipping.url:http://localhost:8086}") String shippingUrl,
                      @Value("${inventory.grpc.target:localhost:50051}") String grpcTarget,
                      @Value("${inventory.grpc.ca:}") String ca,
                      @Value("${inventory.grpc.cert:}") String cert,
                      @Value("${inventory.grpc.key:}") String key,
                      @Value("${services.tls-bundle:}") String bundle, SslBundles ssl) throws SSLException {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3));
        if (!bundle.isBlank()) {
            http.sslContext(ssl.getBundle(bundle).createSslContext());
        }
        var factory = new JdkClientHttpRequestFactory(http.build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        catalog = RestClient.builder().baseUrl(catalogUrl).requestFactory(factory).build();
        inventory = RestClient.builder().baseUrl(inventoryUrl).requestFactory(factory).build();
        shipping = RestClient.builder().baseUrl(shippingUrl).requestFactory(factory).build();
        var grpc = NettyChannelBuilder.forTarget(grpcTarget);
        channel = ca.isBlank() ? grpc.usePlaintext().build()
                : grpc.sslContext(GrpcSslContexts.forClient().trustManager(new File(ca))
                        .keyManager(new File(cert), new File(key)).build()).build();
    }

    Item product(ItemRequest item, String auth) {
        Product product = call("Catalog", () -> catalog.get().uri("/products/{id}", item.productId())
                .header("Authorization", auth).retrieve()
                .onStatus(status -> status.value() == 404, (req, res) -> {
                    throw new ApiError(400, "Product not found: " + item.productId());
                }).body(Product.class));
        if (product == null || product.name() == null || product.price() == null || product.price().signum() < 0) {
            throw new ApiError(502, "Invalid Catalog response.");
        }
        return new Item(item.productId(), product.name(), product.price(), item.quantity());
    }

    void check(ItemRequest item, String auth) {
        var headers = new io.grpc.Metadata();
        headers.put(io.grpc.Metadata.Key.of("authorization", io.grpc.Metadata.ASCII_STRING_MARSHALLER), auth);
        try {
            var response = InventoryServiceGrpc.newBlockingStub(channel)
                    .withInterceptors(io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(headers))
                    .withDeadlineAfter(3, TimeUnit.SECONDS)
                    .checkAvailability(AvailabilityRequest.newBuilder().setProductId(item.productId().toString())
                            .setQuantity(item.quantity()).build());
            if (!response.getAvailable()) {
                throw new ApiError(409, "Insufficient stock.");
            }
        } catch (StatusRuntimeException error) {
            throw switch (error.getStatus().getCode()) {
                case NOT_FOUND, INVALID_ARGUMENT -> new ApiError(400, "Invalid inventory item: " + item.productId());
                case UNAVAILABLE, DEADLINE_EXCEEDED -> new ApiError(503, "Inventory service is unavailable.");
                default -> new ApiError(502, "Inventory service returned an unexpected response.");
            };
        }
    }

    void stock(String action, List<Item> items, String auth, String operationId) {
        var lines = items.stream().map(item -> new ItemRequest(item.productId(), item.quantity())).toList();
        Success result = call("Inventory", () -> inventory.post().uri("/api/inventory/" + action)
                .header("Authorization", auth).header("Idempotency-Key", operationId)
                .body(Map.of("items", lines)).retrieve()
                .onStatus(status -> action.equals("reserve") && status.value() == 409,
                        (req, res) -> { throw new ApiError(409, "Insufficient stock."); })
                .onStatus(status -> action.equals("reserve") && status.value() == 404,
                        (req, res) -> { throw new ApiError(400, "Unknown inventory product."); })
                .body(Success.class));
        if (result == null || !result.success()) {
            throw new ApiError(502, "Invalid Inventory response.");
        }
    }

    void cancelShipment(String orderId, String auth) {
        Shipment shipment = call("Shipping", () -> {
            try {
                Shipment found = shipping.get().uri("/api/shipments/order/{id}", orderId)
                        .header("Authorization", auth).retrieve().body(Shipment.class);
                if (found == null || found.status() == null) {
                    throw new ApiError(502, "Invalid Shipping response.");
                }
                return found;
            } catch (HttpClientErrorException.NotFound missing) {
                return null;
            }
        });
        if (shipment == null || "CANCELLED".equals(shipment.status())) {
            return;
        }
        if (List.of("SHIPPED", "IN_TRANSIT", "DELIVERED").contains(shipment.status())) {
            throw new ApiError(409, "Cannot cancel an order that has already been shipped.");
        }
        if (!"PREPARING".equals(shipment.status()) || shipment.id() == null) {
            throw new ApiError(502, "Invalid Shipping response.");
        }
        call("Shipping", () -> shipping.method(HttpMethod.PATCH)
                .uri("/api/shipments/{id}/status", shipment.id()).header("Authorization", auth)
                .body(Map.of("status", "CANCELLED")).retrieve()
                .onStatus(status -> status.value() == 409, (req, res) -> {
                    throw new ApiError(409, "Shipment cannot be cancelled.");
                }).toBodilessEntity());
    }

    private <T> T call(String service, java.util.function.Supplier<T> request) {
        try {
            return request.get();
        } catch (ResourceAccessException failure) {
            throw new ApiError(503, service + " service is unavailable.");
        } catch (RestClientException failure) {
            throw new ApiError(502, service + " service returned an unexpected response.");
        }
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }

    private record Product(String name, BigDecimal price) {}
    private record Success(boolean success) {}
    private record Shipment(String id, String status) {}
}
