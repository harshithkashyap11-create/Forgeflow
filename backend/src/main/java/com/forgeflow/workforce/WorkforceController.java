package com.forgeflow.workforce;

import com.forgeflow.auth.FactoryAccess;
import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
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
    private final FactoryCalendar calendar;

    private final FactoryAccess access;

    public WorkforceController(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryAccess access, FactoryTime time, FactoryCalendar calendar) {
        this.calendar = calendar;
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
        var commitments = jdbc.queryForList("SELECT a.work_order, a.scheduled_start, a.scheduled_end, a.start_epoch, a.end_epoch, w.required_skill FROM assignments a JOIN work_orders w ON w.code = a.work_order WHERE a.employee_id = ? AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED')", id);
        for (var commitment : commitments) {
            var start = ((java.sql.Timestamp) commitment.get("SCHEDULED_START")).toLocalDateTime();
            var end = ((java.sql.Timestamp) commitment.get("SCHEDULED_END")).toLocalDateTime();
            if (!"Cutting".equals(employee.department().strip())
                || !employee.skill().strip().equalsIgnoreCase((String) commitment.get("REQUIRED_SKILL"))
                || commitment.get("START_EPOCH")==null || commitment.get("END_EPOCH")==null
                || !calendar.available(employee.shiftStart(), employee.shiftEnd(),
                    java.time.Instant.ofEpochSecond(((Number)commitment.get("START_EPOCH")).longValue()),
                    java.time.Instant.ofEpochSecond(((Number)commitment.get("END_EPOCH")).longValue())))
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
            "shifts", jdbc.queryForList("SELECT name,shift_start,shift_end FROM factory_shifts UNION ALL SELECT name,shift_start,shift_end FROM factory_overnight_shifts ORDER BY name"),
            "breaks",jdbc.queryForList("SELECT shift_start,shift_end,break_start,break_end FROM factory_shift_breaks ORDER BY shift_start,break_start"),
            "holidays",jdbc.queryForList("SELECT holiday_date,description FROM factory_holidays ORDER BY holiday_date"));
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
                requireNew("SELECT COUNT(*) FROM (SELECT name FROM factory_shifts UNION ALL SELECT name FROM factory_overnight_shifts) WHERE name=?", name);
                String table=LocalTime.parse(item.shiftStart()).isBefore(LocalTime.parse(item.shiftEnd())) ? "factory_shifts" : "factory_overnight_shifts";
                jdbc.update("INSERT INTO " + table + " VALUES (?,?,?)", name, item.shiftStart(), item.shiftEnd());
            }
            default -> throw new IllegalArgumentException("Select departments, skills or shifts.");
        }
        jdbc.update("INSERT INTO factory_audit (actor,action,subject,detail,recorded_at) VALUES (?,'CATALOG_ADDED',?,?,?)",
            actor.getName(), name, kind, time.now());
        lock.incrementVersion();
    }

    record BreakInput(String shiftStart,String shiftEnd,String start,String end) {}
    record HolidayInput(java.time.LocalDate date,String description) {}

    @PostMapping("/calendar/breaks") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public void addBreak(@RequestBody BreakInput input, Principal principal) {
        lock.lockFactory(); requireManager(principal);
        if (input==null) throw new IllegalArgumentException("Provide a shift and break.");
        var shift=new Employee("Shift","Shift","Shift",input.shiftStart(),input.shiftEnd());
        validateEmployee(shift);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT shift_start,shift_end FROM factory_shifts UNION ALL SELECT shift_start,shift_end FROM factory_overnight_shifts) WHERE shift_start=? AND shift_end=?",Integer.class,input.shiftStart(),input.shiftEnd())==0)
            throw new IllegalArgumentException("Choose a configured shift.");
        try {
            var shiftStart=LocalTime.parse(input.shiftStart()); var shiftEnd=LocalTime.parse(input.shiftEnd());
            var start=LocalTime.parse(input.start()); var end=LocalTime.parse(input.end());
            if (!input.start().matches("\\d{2}:\\d{2}") || !input.end().matches("\\d{2}:\\d{2}") || start.equals(end)) throw new IllegalArgumentException();
            var day=java.time.LocalDate.of(2000,1,1); var from=day.atTime(shiftStart);
            var until=(shiftEnd.isAfter(shiftStart)?day:day.plusDays(1)).atTime(shiftEnd);
            var breakDay=start.isBefore(shiftStart)?day.plusDays(1):day;
            var begin=breakDay.atTime(start); var finish=(end.isAfter(start)?breakDay:breakDay.plusDays(1)).atTime(end);
            if (begin.isBefore(from)||finish.isAfter(until)) throw new IllegalArgumentException();
        } catch (RuntimeException bad) { throw new IllegalArgumentException("Break must fit within the selected shift."); }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_shift_breaks WHERE shift_start=? AND shift_end=? AND break_start=? AND break_end=?",Integer.class,input.shiftStart(),input.shiftEnd(),input.start(),input.end())>0)
            throw new IllegalArgumentException("That break already exists.");
        jdbc.update("INSERT INTO factory_shift_breaks VALUES (?,?,?,?)",input.shiftStart(),input.shiftEnd(),input.start(),input.end());
        validateCurrentCalendar();
        calendarAudit(principal,"SHIFT_BREAK_ADDED",input.shiftStart()+"-"+input.shiftEnd(),input.start()+"-"+input.end());
    }

    @PostMapping("/calendar/holidays") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public void addHoliday(@RequestBody HolidayInput input, Principal principal) {
        lock.lockFactory(); requireManager(principal);
        if (input==null || input.date()==null || input.date().getYear()<1 || input.date().getYear()>9999 || !validText(input.description()))
            throw new IllegalArgumentException("Enter a valid date and holiday description.");
        var day=java.sql.Date.valueOf(input.date());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_holidays WHERE holiday_date=?",Integer.class,day)>0) throw new IllegalArgumentException("That holiday already exists.");
        jdbc.update("INSERT INTO factory_holidays VALUES (?,?)",day,input.description().strip());
        validateCurrentCalendar();
        calendarAudit(principal,"HOLIDAY_ADDED",input.date().toString(),input.description().strip());
    }
    private void validateCurrentCalendar() {
        var rows=jdbc.queryForList("SELECT a.work_order,a.start_epoch,a.end_epoch,e.shift_start,e.shift_end FROM assignments a JOIN employees e ON e.id=a.employee_id WHERE a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED')");
        for (var row:rows) {
            if (row.get("START_EPOCH")==null || row.get("END_EPOCH")==null || !calendar.available((String)row.get("SHIFT_START"),(String)row.get("SHIFT_END"),
                java.time.Instant.ofEpochSecond(((Number)row.get("START_EPOCH")).longValue()),java.time.Instant.ofEpochSecond(((Number)row.get("END_EPOCH")).longValue())))
                throw new CommitmentConflict("Calendar change would invalidate assignment " + row.get("WORK_ORDER") + ".");
        }
    }
    private void calendarAudit(Principal principal,String action,String subject,String detail) {
        jdbc.update("INSERT INTO factory_audit (actor,action,subject,detail,recorded_at) VALUES (?,?,?,?,?)",principal.getName(),action,subject,detail,time.now());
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
        if (jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT shift_start,shift_end FROM factory_shifts UNION ALL SELECT shift_start,shift_end FROM factory_overnight_shifts) WHERE shift_start=? AND shift_end=?", Integer.class,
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
                    || LocalTime.parse(employee.shiftStart()).equals(LocalTime.parse(employee.shiftEnd())))
                throw new IllegalArgumentException("Enter a valid shift shorter than 24 hours.");
        } catch (NullPointerException | DateTimeParseException error) {
            throw new IllegalArgumentException("Enter a valid shift shorter than 24 hours.");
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
