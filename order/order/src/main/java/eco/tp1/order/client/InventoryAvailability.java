package eco.tp1.order.client;

import eco.tp1.order.dto.StockLine;
import eco.tp1.order.exception.ApiException;
import eco.tp1.order.grpc.AvailabilityRequest;
import eco.tp1.order.grpc.InventoryServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@Profile("lab")
public class InventoryAvailability {
    private final ManagedChannel channel;
    private final InventoryServiceGrpc.InventoryServiceBlockingStub stub;

    public InventoryAvailability(@Value("${inventory.grpc.target}") String target) {
        channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        stub = InventoryServiceGrpc.newBlockingStub(channel);
    }

    public void check(StockLine line) {
        var request = AvailabilityRequest.newBuilder()
                .setProductId(Long.toString(line.productId())).setQuantity(line.quantity()).build();
        try {
            if (!stub.withDeadlineAfter(3, TimeUnit.SECONDS).checkAvailability(request).getAvailable()) {
                throw ApiException.conflict("Insufficient stock.");
            }
        } catch (StatusRuntimeException ex) {
            throw switch (ex.getStatus().getCode()) {
                case NOT_FOUND, INVALID_ARGUMENT -> ApiException.badRequest("Invalid inventory item: " + line.productId());
                default -> ApiException.unavailable("Inventory availability check failed.");
            };
        }
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }
}
