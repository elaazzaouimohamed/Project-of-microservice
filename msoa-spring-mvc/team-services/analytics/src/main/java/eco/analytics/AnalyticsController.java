package eco.analytics;

import org.springframework.http.ResponseEntity;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpStatus.*;

@RestController
public class AnalyticsController {
    private final EventStore store;
    private final ReplayService replay;
    private final KafkaListenerEndpointRegistry registry;

    AnalyticsController(EventStore store, ReplayService replay, KafkaListenerEndpointRegistry registry) {
        this.store = store;
        this.replay = replay;
        this.registry = registry;
    }

    @GetMapping("/api/dashboard")
    EventStore.Dashboard dashboard() { return store.dashboard(); }

    @GetMapping("/api/analytics/summary")
    EventStore.Summary summary() { return store.summary(); }

    @GetMapping("/api/analytics/daily")
    List<EventStore.Day> daily() { return store.daily(); }

    @GetMapping(value="/api/analytics/events", produces="application/json")
    String events(@RequestParam(defaultValue="") String type, @RequestParam(defaultValue="") String orderId,
                  @RequestParam(defaultValue="100") int limit, @RequestParam(defaultValue="0") int offset) {
        if (limit < 1 || limit > 500 || offset < 0 || orderId.length() > 64 || type.length() > 50)
            throw new ResponseStatusException(BAD_REQUEST);
        return store.events(type.trim(), orderId.trim(), limit, offset);
    }

    @PostMapping("/api/analytics/replay")
    ResponseEntity<ReplayService.Status> replay() {
        var started = replay.start();
        return started == null ? ResponseEntity.status(CONFLICT).body(replay.status())
                : ResponseEntity.accepted().body(started);
    }

    @GetMapping("/api/analytics/replay")
    ReplayService.Status status() { return replay.status(); }

    @GetMapping("/health/live")
    Map<String,String> live() { return Map.of("status", "UP"); }

    @GetMapping("/health/ready")
    ResponseEntity<?> ready() {
        long rejected = store.rejected();
        int assigned = registry.getListenerContainers().stream()
                .mapToInt(c -> c.getAssignedPartitions() == null ? 0 : c.getAssignedPartitions().size()).sum();
        boolean ready = assigned >= 4;
        return ResponseEntity.status(ready ? OK : SERVICE_UNAVAILABLE)
                .body(Map.of("status", ready ? "UP" : "WAITING_FOR_KAFKA", "partitions", assigned, "rejected", rejected));
    }
}
