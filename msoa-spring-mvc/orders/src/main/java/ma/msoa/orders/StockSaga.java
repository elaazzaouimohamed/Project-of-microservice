package ma.msoa.orders;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static ma.msoa.orders.OrderModels.Item;

@Component
class StockSaga {
    private final JdbcTemplate jdbc;
    private final OrderDependencies dependencies;
    private final TransactionTemplate journal;
    private final ObjectMapper json;
    private final boolean idempotent;

    StockSaga(JdbcTemplate jdbc, OrderDependencies dependencies, PlatformTransactionManager transactions,
              ObjectMapper json, @Value("${inventory.stock.idempotent:false}") boolean idempotent) {
        this.jdbc = jdbc;
        this.dependencies = dependencies;
        this.json = json;
        this.idempotent = idempotent;
        journal = new TransactionTemplate(transactions);
        journal.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void execute(String orderId, String action, List<Item> items, String authorization) {
        String operationId = orderId + ":" + action;
        String payload = payload(items);
        String state = journal.execute(ignored -> {
            int inserted = jdbc.update("""
                    INSERT INTO order_stock_operations (operation_id, order_id, action, state, items)
                    VALUES (?, ?, ?, 'IN_PROGRESS', CAST(? AS jsonb)) ON CONFLICT (operation_id) DO NOTHING
                    """, operationId, orderId, action, payload);
            if (inserted == 1) {
                return "NEW";
            }
            if (idempotent && jdbc.update("""
                    UPDATE order_stock_operations SET state = 'IN_PROGRESS', updated_at = now()
                    WHERE operation_id = ? AND (state = 'UNKNOWN'
                        OR (state = 'IN_PROGRESS' AND updated_at < now() - interval '30 seconds'))
                    """,operationId) == 1) {
                return "NEW";
            }
            return jdbc.queryForObject("SELECT state FROM order_stock_operations WHERE operation_id = ?",
                    String.class, operationId);
        });
        if ("CONFIRMED".equals(state)) {
            return;
        }
        if (!"NEW".equals(state)) {
            throw new ApiError(503, "Inventory operation requires reconciliation: " + operationId);
        }
        try {
            dependencies.stock(action, items, authorization, operationId);
        } catch (ApiError failure) {
            record(operationId, failure.status == 400 || failure.status == 409 ? "REJECTED" : "UNKNOWN");
            throw failure;
        }
        record(operationId, "CONFIRMED");
    }

    private String payload(List<Item> items) {
        var quantities = items.stream()
                .map(item -> new OrderModels.ItemRequest(item.productId(), item.quantity())).toList();
        try {
            return json.writeValueAsString(quantities);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot serialize reservation items", failure);
        }
    }

    private void record(String operationId, String state) {
        journal.executeWithoutResult(ignored -> jdbc.update("""
                UPDATE order_stock_operations SET state = ?, updated_at = now() WHERE operation_id = ?
                """, state, operationId));
    }
}
