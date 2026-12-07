package com.forgeflow.workforce;

import com.forgeflow.concurrency.PlanningLockRepository;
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

    public WorkforceController(JdbcTemplate jdbc, PlanningLockRepository lock) {
        this.jdbc = jdbc;
        this.lock = lock;
    }

    record Employee(String name, String department, String skill, String shiftStart, String shiftEnd) {}
    record Machine(String name, String skill, boolean active) {}

    @GetMapping
    public Map<String, Object> list() {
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
        long id = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1 FROM employees", Long.class);
        jdbc.update("INSERT INTO employees (id, name, department, skill, shift_start, shift_end) VALUES (?, ?, ?, ?, ?, ?)",
            id, employee.name().strip(), employee.department().strip(), employee.skill().strip().toUpperCase(),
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
        long id = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1 FROM machines", Long.class);
        jdbc.update("INSERT INTO machines (id, name, skill, active) VALUES (?, ?, ?, ?)",
            id, machine.name().strip(), machine.skill().strip().toUpperCase(), machine.active() ? 1 : 0);
        audit(actor, "MACHINE_CREATED", id);
        return Map.of("id", id);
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
        jdbc.update("INSERT INTO workforce_audit (actor, action, resource_id, recorded_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)",
            actor.getName(), action, id);
        lock.incrementVersion();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid(IllegalArgumentException error) {
        return Map.of("message", error.getMessage());
    }
}
