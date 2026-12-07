package com.forgeflow.auth;

import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountAdministration {
    private final JdbcTemplate jdbc;
    private final FactoryAccess access;
    private final PlanningLockRepository lock;
    private final FactoryTime time;
    private final BCryptPasswordEncoder encoder;

    AccountAdministration(JdbcTemplate jdbc, FactoryAccess access, PlanningLockRepository lock,
                          BCryptPasswordEncoder encoder, FactoryTime time) {
        this.jdbc = jdbc;
        this.access = access;
        this.lock = lock;
        this.encoder = encoder;
        this.time = time;
    }

    public record Provision(String username, long employeeId, String role, String password) {}

    public List<Map<String, Object>> list(String actor) {
        authorized(actor);
        return jdbc.queryForList("""
            SELECT a.username,a.employee_id,e.name,e.department,a.role,a.enabled,a.factory_scope
            FROM employee_accounts a JOIN employees e ON e.id=a.employee_id ORDER BY a.username
            """);
    }

    public List<Map<String, Object>> responsibilities(String actor) {
        authorized(actor);
        return jdbc.queryForList("SELECT username,responsibility FROM account_responsibilities ORDER BY username,responsibility");
    }

    @Transactional
    public void updateResponsibilities(String actor, String username, List<String> responsibilities) {
        lock.lockFactory();
        authorized(actor);
        var departments = jdbc.queryForList("""
            SELECT e.department FROM employee_accounts a JOIN employees e ON e.id=a.employee_id
            WHERE a.username=? AND a.factory_scope=0 AND a.role<>'EXECUTIVE'
            """, String.class, username);
        if (departments.isEmpty()) throw new IllegalArgumentException("Choose an ordinary departmental account.");
        if (responsibilities == null || responsibilities.size() > FactoryAccess.Responsibility.values().length)
            throw new IllegalArgumentException("Select the account's departmental responsibilities.");
        var grants = new java.util.TreeSet<FactoryAccess.Responsibility>();
        for (String role : responsibilities) {
            if (role == null) throw new IllegalArgumentException("Select a valid departmental responsibility.");
            var grant = FactoryAccess.Responsibility.valueOf(role);
            if (!grant.department.equals(departments.getFirst()))
                throw new IllegalArgumentException("This responsibility requires the " + grant.department + " department.");
            grants.add(grant);
        }
        var previous = jdbc.queryForList("SELECT responsibility FROM account_responsibilities WHERE username=? ORDER BY responsibility",
            String.class, username);
        var next = grants.stream().map(Enum::name).sorted().toList();
        if (previous.equals(next)) return;
        jdbc.update("DELETE FROM account_responsibilities WHERE username=?", username);
        for (String role : next)
            jdbc.update("INSERT INTO account_responsibilities (username,responsibility) VALUES (?,?)", username, role);
        jdbc.update("UPDATE employee_accounts SET session_generation=session_generation+1 WHERE username=?", username);
        jdbc.update("""
            INSERT INTO factory_audit (actor,action,subject,detail,recorded_at)
            VALUES (?,'ACCOUNT_RESPONSIBILITIES_UPDATED',?,?,?)
            """, actor, username, previous + " → " + next, time.now());
        lock.incrementVersion();
    }

    public String username(Provision request) {
        if (request.username() == null || !request.username().matches("[a-zA-Z0-9._-]{3,60}")) {
            throw new IllegalArgumentException("Use 3–60 letters, numbers, dots, dashes or underscores for the username.");
        }
        return request.username().toLowerCase(Locale.ROOT);
    }

    public String prepare(String actor, Provision request) {
        authorized(actor);
        if (request.role() == null || !List.of("WORKER", "SUPERVISOR", "MANAGER", "EXECUTIVE").contains(request.role()))
            throw new IllegalArgumentException("Select a valid employee role.");
        return encode(request.password());
    }

    private String encode(String password) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("Use a password of at least 12 characters and no more than 72 UTF-8 bytes.");
        return encoder.encode(password);
    }

    @Transactional
    public void provision(String actor, Provision request, String username, String hash) {
        lock.lockFactory();
        authorized(actor);
        insert(request.employeeId(), request.role(), username, hash, 0);
        audit(actor, "ACCOUNT_PROVISIONED", username);
    }

    @Transactional
    public void setEnabled(String actor, String username, boolean enabled) {
        lock.lockFactory();
        authorized(actor);
        if (jdbc.update("UPDATE employee_accounts SET enabled=?,session_generation=session_generation+1 WHERE username=? AND factory_scope=0",
            enabled ? 1 : 0, username) != 1) {
            throw new IllegalArgumentException("Select an existing account without factory-wide authority.");
        }
        audit(actor, enabled ? "ACCOUNT_ENABLED" : "ACCOUNT_DISABLED", username);
    }

    public String bootstrapHash(String password) { return encode(password); }

    @Transactional
    public void bootstrap(long employee, String username, String hash) {
        lock.lockFactory();
        if (jdbc.queryForObject("SELECT COUNT(*) FROM employee_accounts WHERE factory_scope=1 AND enabled=1", Integer.class) > 0)
            throw new IllegalArgumentException("A factory manager already exists.");
        insert(employee, "MANAGER", username(new Provision(username, employee, "MANAGER", null)), hash, 1);
        audit("schema-operator", "MANAGER_BOOTSTRAPPED", username);
    }

    private void insert(long employee, String role, String username, String hash, int factoryScope) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM employees WHERE id=?", Integer.class, employee) != 1)
            throw new IllegalArgumentException("Select an existing employee.");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM employee_accounts WHERE username=?", Integer.class, username) != 0)
            throw new IllegalArgumentException("That username is already in use.");
        jdbc.update("""
            INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled,factory_scope)
            VALUES (?,?,?,?,1,?)
            """, username, employee, hash, role, factoryScope);
    }

    private void authorized(String actor) {
        var principal = access.actor(actor);
        principal.require(principal.manager());
    }

    private void audit(String actor, String action, String username) {
        jdbc.update("INSERT INTO factory_audit (actor,action,subject,recorded_at) VALUES (?,?,?,?)",
            actor, action, username, time.now());
        lock.incrementVersion();
    }
}
