package com.forgeflow;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
    private final DataSource dataSource;

    HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/api/v1/health")
    ResponseEntity<Health> health() {
        try (var connection = dataSource.getConnection()) {
            if (connection.isValid(2)) {
                return ResponseEntity.ok(new Health("UP"));
            }
        } catch (SQLException unavailable) {
            return ResponseEntity.status(503).body(new Health("DOWN"));
        }
        return ResponseEntity.status(503).body(new Health("DOWN"));
    }

    record Health(String status) {}
}
