package ma.msoa.common;

import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    private final ObjectProvider<DataSource> dataSources;

    public HealthController(ObjectProvider<DataSource> dataSources) {
        this.dataSources = dataSources;
    }

    @GetMapping("/actuator/health")
    public ResponseEntity<Map<String, String>> health() {
        DataSource dataSource = dataSources.getIfAvailable();
        if (dataSource == null) {
            return ResponseEntity.ok(Map.of("status", "UP"));
        }
        try (var connection = dataSource.getConnection()) {
            if (connection.isValid(1)) {
                return ResponseEntity.ok(Map.of("status", "UP"));
            }
        } catch (SQLException unavailable) {
            return unavailable();
        }
        return unavailable();
    }

    private ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
    }
}
