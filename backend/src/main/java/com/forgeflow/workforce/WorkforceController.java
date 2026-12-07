package com.forgeflow.workforce;

import com.forgeflow.auth.FactoryAccess;
import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import java.security.Principal;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workforce")
public class WorkforceController {
    private final JdbcTemplate jdbc;
    private final PlanningLockRepository lock;
    private final FactoryTime time;

    private final FactoryAccess access;

    public WorkforceController(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryAccess access, FactoryTime time) {
        this.time = time;
        this.access = access;
        this.jdbc = jdbc;
        this.lock = lock;
    }

    record Employee(String name, String department, String skill, String shiftStart, String shiftEnd) {}
    record Machine(String name, String skill, boolean active) {}

    @GetMapping
    public Map<String, Object> list(Principal actor) {
        requireManager(actor);
        return Map.of(
            "employees", jdbc.queryForList("SELECT id, name, department, skill, shift_start, shift_end FROM employees ORDER BY id"),
            "machines", jdbc.queryForList("SELECT id, name, skill, active FROM machines ORDER BY id")
        );
    }

    @PostMapping("/employees")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Long> createEmployee(@RequestBody Employee employee, Principal actor) {
        validateEmployee(employee);
        lock.lockFactory();
        requireManager(actor);
        requireCatalog(employee);
        long id = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1 FROM employees", Long.class);
        jdbc.update("INSERT INTO employees (id, name, department, skill, shift_start, shift_end) VALUES (?, ?, ?, ?, ?, ?)",
            id, employee.name().strip(), employee.department().strip(), employee.skill().strip().toUpperCase(java.util.Locale.ROOT),
            employee.shiftStart(), employee.shiftEnd());
        audit(actor, "EMPLOYEE_CREATED", id);
        return Map.of("id", id);
    }

    @PostMapping("/machines")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Long> createMachine(@RequestBody Machine machine, Principal actor) {
        validateMachine(machine);
        lock.lockFactory();
        requireManager(actor);
        requireSkill(machine.skill());
        long id = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1 FROM machines", Long.class);
        jdbc.update("INSERT INTO machines (id, name, skill, active) VALUES (?, ?, ?, ?)",
            id, machine.name().strip(), machine.skill().strip().toUpperCase(java.util.Locale.ROOT), machine.active() ? 1 : 0);
        audit(actor, "MACHINE_CREATED", id);
        return Map.of("id", id);
    }

    @PutMapping("/employees/{id}")
    @Transactional
    public Map<String, Long> updateEmployee(@PathVariable long id, @RequestBody Employee employee, Principal actor) {
        validateEmployee(employee);
        lock.lockFactory();
        requireManager(actor);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM employees WHERE id = ?", Integer.class, id) == 0)
            throw new IllegalArgumentException("Unknown employee.");
        var commitments = jdbc.queryForList("SELECT a.work_order, a.scheduled_start, a.scheduled_end, w.required_skill FROM assignments a JOIN work_orders w ON w.code = a.work_order WHERE a.employee_id = ? AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED')", id);
        for (var commitment : commitments) {
            var start = ((java.sql.Timestamp) commitment.get("SCHEDULED_START")).toLocalDateTime();
            var end = ((java.sql.Timestamp) commitment.get("SCHEDULED_END")).toLocalDateTime();
            if (!"Cutting".equals(employee.department().strip())
                || !employee.skill().strip().equalsIgnoreCase((String) commitment.get("REQUIRED_SKILL"))
                || !start.toLocalDate().equals(end.toLocalDate())
                || start.toLocalTime().isBefore(LocalTime.parse(employee.shiftStart()))
                || end.toLocalTime().isAfter(LocalTime.parse(employee.shiftEnd())))
                throw new CommitmentConflict("Change would invalidate assignment " + commitment.get("WORK_ORDER") + " (" + start + " to " + end + ").");
        }
        requireCatalog(employee);
        jdbc.update("UPDATE employees SET name=?, department=?, skill=?, shift_start=?, shift_end=? WHERE id=?", employee.name().strip(), employee.department().strip(), employee.skill().strip().toUpperCase(java.util.Locale.ROOT), employee.shiftStart(), employee.shiftEnd(), id);
        audit(actor, "EMPLOYEE_UPDATED", id);
        return Map.of("id", id);
    }

    @PutMapping("/machines/{id}")
    @Transactional
    public Map<String, Long> updateMachine(@PathVariable long id, @RequestBody Machine machine, Principal actor) {
        validateMachine(machine);
        lock.lockFactory();
        requireManager(actor);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM machines WHERE id = ?", Integer.class, id) == 0)
            throw new IllegalArgumentException("Unknown machine.");
        var commitments = jdbc.queryForList("SELECT a.work_order, a.scheduled_start, a.scheduled_end, w.required_skill FROM assignments a JOIN work_orders w ON w.code = a.work_order WHERE a.machine_id = ? AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED')", id);
        for (var commitment : commitments) {
            if (!machine.active() || !machine.skill().strip().equalsIgnoreCase((String) commitment.get("REQUIRED_SKILL")))
                throw new CommitmentConflict("Change would invalidate assignment " + commitment.get("WORK_ORDER") + " (" + commitment.get("SCHEDULED_START") + " to " + commitment.get("SCHEDULED_END") + ").");
        }
        requireSkill(machine.skill());
        jdbc.update("UPDATE machines SET name=?, skill=?, active=? WHERE id=?", machine.name().strip(), machine.skill().strip().toUpperCase(java.util.Locale.ROOT), machine.active() ? 1 : 0, id);
        audit(actor, "MACHINE_UPDATED", id);
        return Map.of("id", id);
    }

    record CatalogItem(String name, String shiftStart, String shiftEnd) {}

    @GetMapping("/catalog")
    public Map<String, Object> catalog(Principal actor) {
        requireManager(actor);
        return Map.of("departments", jdbc.queryForList("SELECT name FROM factory_departments ORDER BY name", String.class),
            "skills", jdbc.queryForList("SELECT code FROM factory_skills ORDER BY code", String.class),
            "shifts", jdbc.queryForList("SELECT name,shift_start,shift_end FROM factory_shifts ORDER BY name"));
    }

    @PostMapping("/catalog/{kind}")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public void addCatalogItem(@PathVariable String kind, @RequestBody CatalogItem item, Principal actor) {
        lock.lockFactory();
        requireManager(actor);
        if (!validText(item.name())) throw new IllegalArgumentException("Enter a catalog name.");
        String name = item.name().strip();
        switch (kind) {
            case "departments" -> {
                requireNew("SELECT COUNT(*) FROM factory_departments WHERE name=?", name);
                jdbc.update("INSERT INTO factory_departments VALUES (?)", name);
            }
            case "skills" -> {
                name = name.toUpperCase(java.util.Locale.ROOT);
                requireNew("SELECT COUNT(*) FROM factory_skills WHERE code=?", name);
                jdbc.update("INSERT INTO factory_skills VALUES (?)", name);
            }
            case "shifts" -> {
                validateEmployee(new Employee("Shift", "Shift", "Shift", item.shiftStart(), item.shiftEnd()));
                requireNew("SELECT COUNT(*) FROM factory_shifts WHERE name=?", name);
                jdbc.update("INSERT INTO factory_shifts VALUES (?,?,?)", name, item.shiftStart(), item.shiftEnd());
            }
            default -> throw new IllegalArgumentException("Select departments, skills or shifts.");
        }
        jdbc.update("INSERT INTO factory_audit (actor,action,subject,detail,recorded_at) VALUES (?,'CATALOG_ADDED',?,?,?)",
            actor.getName(), name, kind, time.now());
        lock.incrementVersion();
    }

    private void requireNew(String query, String key) {
        if (jdbc.queryForObject(query, Integer.class, key) != 0)
            throw new IllegalArgumentException("That catalog item already exists.");
    }

    private void requireManager(Principal principal) {
        var actor = access.actor(principal.getName());
        actor.require(actor.manager());
    }

    private void requireCatalog(Employee employee) {
        requireSkill(employee.skill());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_departments WHERE name=?", Integer.class,
            employee.department().strip()) == 0) throw new IllegalArgumentException("Choose a configured department.");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_shifts WHERE shift_start=? AND shift_end=?", Integer.class,
            employee.shiftStart(), employee.shiftEnd()) == 0) throw new IllegalArgumentException("Choose a configured shift.");
    }

    private void requireSkill(String skill) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_skills WHERE code=?", Integer.class,
            skill.strip().toUpperCase(java.util.Locale.ROOT)) == 0) throw new IllegalArgumentException("Choose a configured skill.");
    }

    private static class CommitmentConflict extends RuntimeException {
        CommitmentConflict(String message) { super(message); }
    }

    @ExceptionHandler(CommitmentConflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> conflict(CommitmentConflict error) {
        return Map.of("message", error.getMessage());
    }

    private void validateEmployee(Employee employee) {
        if (employee == null || !validText(employee.name()) || !validText(employee.department())
                || !validText(employee.skill())) throw new IllegalArgumentException("Enter a name, department and skill.");
        try {
            if (!employee.shiftStart().matches("\\d{2}:\\d{2}") || !employee.shiftEnd().matches("\\d{2}:\\d{2}")
                    || !LocalTime.parse(employee.shiftStart()).isBefore(LocalTime.parse(employee.shiftEnd())))
                throw new IllegalArgumentException("Enter a valid same-day shift.");
        } catch (NullPointerException | DateTimeParseException error) {
            throw new IllegalArgumentException("Enter a valid same-day shift.");
        }
    }

    private void validateMachine(Machine machine) {
        if (machine == null || !validText(machine.name()) || !validText(machine.skill()))
            throw new IllegalArgumentException("Enter a machine name and skill.");
    }

    private boolean validText(String value) {
        return value != null && !value.isBlank() && value.strip().length() <= 100;
    }

    private void audit(Principal actor, String action, long id) {
        jdbc.update("INSERT INTO workforce_audit (actor, action, resource_id, recorded_at) VALUES (?, ?, ?, ?)",
            actor.getName(), action, id, time.now());
        lock.incrementVersion();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid(IllegalArgumentException error) {
        return Map.of("message", error.getMessage());
    }
}
