package com.forgeflow.auth;

import java.util.Set;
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
        var base = jdbc.query("""
            SELECT a.username, a.employee_id, a.role, a.factory_scope, e.department
            FROM employee_accounts a JOIN employees e ON e.id = a.employee_id
            WHERE a.username = ? AND a.enabled = 1
            """, (row, i) -> new Actor(row.getString(1), row.getLong(2),
                row.getString(3), row.getInt(4) == 1, row.getString(5), Set.of()), username)
            .stream().findFirst().orElseThrow(() -> new AccessDeniedException("Account is unavailable."));
        var grants = jdbc.queryForList("SELECT responsibility FROM account_responsibilities WHERE username=?", String.class, username);
        var responsibilities = grants.stream().map(Responsibility::valueOf)
            .filter(grant -> grant.department.equals(base.department())).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new Actor(base.username(), base.employeeId(), base.role(), base.factoryScope(), base.department(), responsibilities);
    }

    public enum Responsibility {
        QUALITY_INSPECTOR("Quality"),
        FINANCE_CLERK("Finance"),
        FINANCE_MANAGER("Finance"),
        PROCUREMENT_CLERK("Procurement"),
        SALES_MANAGER("Sales");

        final String department;
        Responsibility(String department) { this.department = department; }
    }

    public record Actor(String username, long employeeId, String role, boolean factoryScope, String department,
                        Set<Responsibility> responsibilities) {
        public boolean manager() { return "MANAGER".equals(role) && factoryScope; }
        public boolean executive() { return "EXECUTIVE".equals(role); }
        public boolean in(String name) { return name.equals(department); }
        public boolean cutting() {
            return manager() || (in("Cutting") && ("MANAGER".equals(role) || "SUPERVISOR".equals(role)));
        }
        public boolean operations(String name) { return manager() || (!executive() && in(name)); }

        public boolean quality() { return cutting() || responsibilities.contains(Responsibility.QUALITY_INSPECTOR); }
        public boolean financeRecord() { return financeReverse() || responsibilities.contains(Responsibility.FINANCE_CLERK); }
        public boolean financeReverse() { return manager() || responsibilities.contains(Responsibility.FINANCE_MANAGER); }
        public boolean financeView() { return executive() || financeRecord(); }
        public boolean salesApproval() { return manager() || executive() || responsibilities.contains(Responsibility.SALES_MANAGER); }
        public boolean procurement() { return manager() || responsibilities.contains(Responsibility.PROCUREMENT_CLERK); }

        public void require(boolean allowed) {
            if (!allowed) throw new AccessDeniedException("Your account cannot perform this action.");
        }
    }
}
