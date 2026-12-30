package eco.analytics;

import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
public class ReplayService {
    private static final Logger log = LoggerFactory.getLogger(ReplayService.class);
    private final EventStore store;
    private final String brokers;
    public record Status(String state, long scanned, Instant startedAt, Instant finishedAt) {}
    private volatile Status status = new Status("IDLE", 0, null, null);

    ReplayService(EventStore store, @Value("${spring.kafka.bootstrap-servers}") String brokers) {
        this.store = store;
        this.brokers = brokers;
    }

    public Status status() { return status; }

    public synchronized Status start() {
        if (status.state().equals("RUNNING")) return null;
        Status started = new Status("RUNNING", 0, Instant.now(), null);
        status = started;
        Thread.ofVirtual().name("analytics-replay").start(() -> replay(started.startedAt()));
        return started;
    }

    private void replay(Instant start) {
        long count = 0;
        // Manual assignment without a group leaves live consumer offsets untouched.
        Map<String,Object> config = Map.of("bootstrap.servers", brokers, "enable.auto.commit", false,
                "auto.offset.reset", "none", "allow.auto.create.topics", false, "default.api.timeout.ms", 30000);
        try (var reader = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (String topic : List.of("orders", "payments", "shipments", "inventory-events")) {
                var info = reader.partitionsFor(topic);
                if (info.isEmpty()) throw new IllegalStateException("Missing topic " + topic);
                info.forEach(p -> partitions.add(new TopicPartition(topic, p.partition())));
            }
            reader.assign(partitions);
            var end = reader.endOffsets(partitions);
            reader.beginningOffsets(partitions).forEach((p, offset) -> reader.seek(p, offset));
            long lastProgress = System.nanoTime();
            while (partitions.stream().anyMatch(p -> reader.position(p) < end.get(p))) {
                var records = reader.poll(Duration.ofSeconds(1));
                if (records.isEmpty() && System.nanoTime() - lastProgress > Duration.ofMinutes(1).toNanos())
                    throw new IllegalStateException("Replay stalled");
                for (var record : records) {
                    if (record.offset() < end.get(new TopicPartition(record.topic(),record.partition()))) {
                        store.consume(record);
                        count++;
                        lastProgress = System.nanoTime();
                    }
                }
                status = new Status("RUNNING", count, start, null);
            }
            store.rebuild();
            status = new Status("COMPLETED", count, start, Instant.now());
        } catch (RuntimeException failure) {
            log.error("Replay failed", failure);
            status = new Status("FAILED", count, start, Instant.now());
        }
    }
}
