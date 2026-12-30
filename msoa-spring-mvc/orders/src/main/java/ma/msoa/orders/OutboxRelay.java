package ma.msoa.orders;

import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class OutboxRelay {
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;

    OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
    }

    @Scheduled(fixedDelayString = "${orders.outbox.delay:1000}")
    public void publish() {
        for (int index = 0; index < 20; index++) {
            if (!Boolean.TRUE.equals(transaction.execute(ignored -> publishNext()))) {
                return;
            }
        }
    }

    private boolean publishNext() {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(8084)", Boolean.class))) {
            return false;
        }
        var events = jdbc.query("SELECT id, order_id, payload FROM order_outbox ORDER BY id LIMIT 1",
                (row, index) -> new Event(row.getLong("id"), row.getString("order_id"), row.getString("payload")));
        if (events.isEmpty()) {
            return false;
        }
        Event event = events.get(0);
        try {
            kafka.send("orders", event.orderId(), event.payload()).get(7, TimeUnit.SECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Order outbox interrupted", failure);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            throw new IllegalStateException("Order event publication failed", failure);
        }
        jdbc.update("DELETE FROM order_outbox WHERE id = ?", event.id());
        return true;
    }

    private record Event(long id, String orderId, String payload) {}
}
