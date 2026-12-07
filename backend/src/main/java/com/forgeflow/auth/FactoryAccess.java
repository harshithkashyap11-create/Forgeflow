package com.forgeflow.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
public class FactoryAccess {
    private final JdbcTemplate jdbc;

    public FactoryAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Actor actor(String username) {
        return jdbc.query("""
            SELECT a.username, a.employee_id, a.role, a.factory_scope, e.department
            FROM employee_accounts a JOIN employees e ON e.id = a.employee_id
            WHERE a.username = ? AND a.enabled = 1
            """, (row, i) -> new Actor(row.getString(1), row.getLong(2),
                row.getString(3), row.getInt(4) == 1, row.getString(5)), username)
            .stream().findFirst().orElseThrow(() -> new AccessDeniedException("Account is unavailable."));
    }

    public record Actor(String username, long employeeId, String role, boolean factoryScope, String department) {
        public boolean manager() { return "MANAGER".equals(role) && factoryScope; }
        public boolean executive() { return "EXECUTIVE".equals(role); }
        public boolean in(String name) { return name.equals(department); }
        public boolean cutting() {
            return manager() || (in("Cutting") && ("MANAGER".equals(role) || "SUPERVISOR".equals(role)));
        }
        public boolean operations(String name) { return manager() || (!executive() && in(name)); }

        public void require(boolean allowed) {
            if (!allowed) throw new AccessDeniedException("Your account cannot perform this action.");
        }
    }
}
