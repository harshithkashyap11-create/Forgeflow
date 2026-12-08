package com.forgeflow.assignments;

import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import com.forgeflow.notifications.OperationNotifications;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssignmentService {
  private final JdbcTemplate jdbc;
  private final PlanningLockRepository lock;
  private final FactoryTime time;
  private final FactoryCalendar calendar;
  private final OperationNotifications notifications;

  public AssignmentService(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryTime time, FactoryCalendar calendar, OperationNotifications notifications) {
    this.notifications = notifications;
    this.calendar = calendar;
    this.time = time;
    this.jdbc = jdbc;
    this.lock = lock;
  }

  public List<Assignment> list() {
    return jdbc.query(
        "SELECT a.id, a.work_order, a.employee_id, a.machine_id, a.scheduled_start, a.scheduled_end"
            + " FROM assignments a JOIN employees e ON e.id = a.employee_id WHERE e.department ="
            + " 'Cutting' AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED') ORDER BY a.scheduled_start, a.id",
        (r, n) ->
            new Assignment(
                r.getLong(1),
                r.getString(2),
                r.getLong(3),
                r.getLong(4),
                r.getTimestamp(5).toLocalDateTime(),
                r.getTimestamp(6).toLocalDateTime()));
  }

  public Map<String, Object> options() {
    List<Map<String, Object>> employees =
        jdbc.query(
            "SELECT id, name, department, shift_start, shift_end FROM employees WHERE department ="
                + " 'Cutting' ORDER BY id",
            (r, n) ->
                Map.of(
                    "id",
                    r.getLong(1),
                    "name",
                    r.getString(2),
                    "department",
                    r.getString(3),
                    "shiftStart",
                    r.getString(4),
                    "shiftEnd",
                    r.getString(5)));
    List<Map<String, Object>> machines =
        jdbc.query(
            "SELECT m.id,m.name FROM machines m JOIN factory_machine_capabilities c ON c.machine_id=m.id WHERE m.active=1 AND c.skill_code='CUTTING' ORDER BY m.id",
            (r, n) -> Map.of("id", r.getLong(1), "name", r.getString(2)));
    List<Map<String, Object>> orders =
        jdbc.query(
            "SELECT code, label FROM work_orders w WHERE material_ready = 1 AND required_skill ="
                + " 'CUTTING' AND NOT EXISTS (SELECT 1 FROM assignments a WHERE a.work_order ="
                + " w.code AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED')) ORDER BY code",
            (r, n) -> Map.of("code", r.getString(1), "label", r.getString(2)));
    return Map.of(
        "employees",
        employees,
        "machines",
        machines,
        "workOrders",
        orders,
        "demoDate",
        "2027-01-12");
  }

  @Transactional
  public void check(AssignmentRequest request) {
    lock.lockFactory();
    validate(request);
  }

  @Transactional
  public Assignment create(AssignmentRequest request, String actor) {
    lock.lockFactory();
    validate(request);
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          PreparedStatement p =
              connection.prepareStatement(
                  "INSERT INTO assignments (work_order, employee_id, machine_id, scheduled_start,"
                      + " scheduled_end, status, created_by, start_epoch, end_epoch) VALUES (?, ?, ?, ?, ?, 'ASSIGNED', ?, ?, ?)",
                  new String[] {"id"});
          p.setString(1, request.workOrder());
          p.setLong(2, request.employeeId());
          p.setLong(3, request.machineId());
          p.setObject(4, request.scheduledStart());
          p.setObject(5, request.scheduledEnd());
          p.setString(6, actor);
          p.setLong(7, time.instant(request.scheduledStart()).getEpochSecond());
          p.setLong(8, time.instant(request.scheduledEnd()).getEpochSecond());
          return p;
        },
        keys);
    long id = Objects.requireNonNull(keys.getKey()).longValue();
    jdbc.update(
        "INSERT INTO assignment_audit (assignment_id, work_order, actor, action, recorded_at)"
            + " VALUES (?, ?, ?, 'CREATED', ?)",
        id,
        request.workOrder(),
        actor, time.now());
    notifications.assigned(id, request.employeeId(), request.workOrder());
    lock.incrementVersion();
    return new Assignment(
        id,
        request.workOrder(),
        request.employeeId(),
        request.machineId(),
        request.scheduledStart(),
        request.scheduledEnd());
  }

  private void validate(AssignmentRequest r) {
    if (r == null
        || r.workOrder() == null
        || r.workOrder().isBlank()
        || r.employeeId() == null
        || r.machineId() == null
        || r.scheduledStart() == null
        || r.scheduledEnd() == null
        || !r.scheduledStart().isBefore(r.scheduledEnd()))
      throw new IllegalArgumentException(
          "Provide a work order, employee, machine and a valid time interval.");
    if (!validTimestamp(r.scheduledStart()) || !validTimestamp(r.scheduledEnd())) {
      throw new IllegalArgumentException(
          "Assignment times must use whole seconds and years from 0001 through 9999.");
    }
    var startInstant=time.instant(r.scheduledStart());
    var endInstant=time.instant(r.scheduledEnd());
    if (!startInstant.isBefore(endInstant)) throw new IllegalArgumentException("Assignment end must be after its start in factory time.");
    if (jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE status IN ('ASSIGNED','IN_PROGRESS','PAUSED') AND (start_epoch IS NULL OR end_epoch IS NULL)",Integer.class)>0)
      throw new IllegalStateException("An existing commitment lacks instant values; stop writers and complete the migration.");
    var employees =
        jdbc.queryForList(
            """
            SELECT skill,shift_start,shift_end FROM employees WHERE id=?
            AND (department='Cutting' OR EXISTS (SELECT 1 FROM routed_jobs WHERE work_order=?))
            """,
            r.employeeId(), r.workOrder());
    var machines =
        jdbc.queryForList("SELECT active FROM machines WHERE id = ?", r.machineId());
    var orders =
        jdbc.queryForList(
            "SELECT required_skill, material_ready FROM work_orders WHERE code = ?", r.workOrder());
    if (employees.isEmpty() || machines.isEmpty() || orders.isEmpty())
      throw new IllegalArgumentException("Unknown employee, machine or work order.");
    var employee = employees.get(0);
    var machine = machines.get(0);
    var order = orders.get(0);
    var requiredSkill = order.get("REQUIRED_SKILL");
    boolean qualified = Objects.equals(employee.get("SKILL"), requiredSkill) ||
        jdbc.queryForObject("SELECT COUNT(*) FROM employee_additional_skills WHERE employee_id=? AND skill_code=?",
            Integer.class, r.employeeId(), requiredSkill) != 0;
    boolean compatible = jdbc.queryForObject(
        "SELECT COUNT(*) FROM factory_machine_capabilities WHERE machine_id=? AND skill_code=?",
        Integer.class, r.machineId(), requiredSkill) != 0;
    if (!qualified
        || !compatible
        || ((Number) machine.get("ACTIVE")).intValue() != 1
        || ((Number) order.get("MATERIAL_READY")).intValue() != 1)
      reject(
          "Employee skill, machine availability or material readiness does not meet the work order"
              + " requirements.");
    var outages = jdbc.queryForList("""
        SELECT reason FROM resource_disruptions WHERE (kind='EMPLOYEE' AND resource_id=?)
        OR (kind='MACHINE' AND resource_id=?)
        """, String.class, r.employeeId(), r.machineId());
    if (!outages.isEmpty()) reject("Resource disruption: " + String.join("; ", outages));
    if (jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE status IN ('IN_PROGRESS','PAUSED')"
        + " AND (employee_id=? OR machine_id=?)", Integer.class, r.employeeId(), r.machineId()) > 0)
      reject("Employee or machine is occupied by started or paused work.");
    LocalTime shiftStart = LocalTime.parse((String) employee.get("SHIFT_START"));
    LocalTime shiftEnd = LocalTime.parse((String) employee.get("SHIFT_END"));
    if (calendar.onLeave(r.employeeId(), startInstant, endInstant))
      reject("Employee is on leave during the requested time.");
    if (!calendar.available(shiftStart.toString(),shiftEnd.toString(),startInstant,endInstant))
      reject("Assignment must fit the employee shift and avoid breaks and holidays.");
    if (jdbc.queryForObject(
            "SELECT COUNT(*) FROM assignments WHERE work_order = ? AND status IN"
                + " ('ASSIGNED','IN_PROGRESS','PAUSED')",
            Integer.class,
            r.workOrder())
        > 0) reject("This work order already has an active assignment.");
    var conflicts = conflicts(r, startInstant, endInstant);
    if (!conflicts.isEmpty()) {
      Duration duration = Duration.between(startInstant, endInstant);
      java.time.Instant candidateInstant = startInstant;
      while (true) {
        var overlapping = conflicts(r, candidateInstant, candidateInstant.plus(duration));
        if (overlapping.isEmpty()) break;
        candidateInstant = overlapping.stream().map(Booking::endInstant).max(java.time.Instant::compareTo).orElseThrow();
      }
      LocalDateTime candidate = time.local(candidateInstant);
      LocalDateTime end = time.local(candidateInstant.plus(duration));
      try { if (!time.instant(candidate).equals(candidateInstant) || !time.instant(end).equals(candidateInstant.plus(duration))) candidate = null; }
      catch (IllegalArgumentException ambiguous) { candidate = null; }
      if (candidate == null || calendar.onLeave(r.employeeId(), candidateInstant, candidateInstant.plus(duration)) || !calendar.available(shiftStart.toString(),shiftEnd.toString(),candidateInstant,candidateInstant.plus(duration))) {
        candidate = null;
        end = null;
      }
      List<Map<String, Object>> visibleConflicts =
          conflicts.stream().map(Booking::visibleDetails).toList();
      throw new AssignmentConflictException(
          "Employee or machine is already assigned during this time.",
          visibleConflicts,
          candidate,
          end);
    }
  }

  private boolean validTimestamp(LocalDateTime time) {
    return time.getYear() >= 1 && time.getYear() <= 9999 && time.getNano() == 0;
  }

  private record Booking(
      long id,
      String workOrder,
      long employeeId,
      long machineId,
      LocalDateTime scheduledStart,
      LocalDateTime scheduledEnd,
      java.time.Instant endInstant,
      String department) {
    Map<String, Object> visibleDetails() {
      if (!"Cutting".equals(department)) {
        return Map.of("resource", "machine", "message", "The selected machine is unavailable.");
      }
      return Map.of(
          "id",
          id,
          "workOrder",
          workOrder,
          "employeeId",
          employeeId,
          "machineId",
          machineId,
          "scheduledStart",
          scheduledStart,
          "scheduledEnd",
          scheduledEnd);
    }
  }

  private List<Booking> conflicts(AssignmentRequest r, java.time.Instant start, java.time.Instant end) {
    return jdbc.query(
        "SELECT a.id, a.work_order, a.employee_id, a.machine_id, a.scheduled_start,"
            + " a.scheduled_end, a.end_epoch, e.department FROM assignments a JOIN employees e ON e.id ="
            + " a.employee_id WHERE a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED') AND"
            + " (a.employee_id = ? OR a.machine_id = ?) AND a.start_epoch < ? AND"
            + " a.end_epoch > ? ORDER BY a.start_epoch",
        (row, n) ->
            new Booking(
                row.getLong(1),
                row.getString(2),
                row.getLong(3),
                row.getLong(4),
                row.getTimestamp(5).toLocalDateTime(),
                row.getTimestamp(6).toLocalDateTime(),
                java.time.Instant.ofEpochSecond(row.getLong(7)),
                row.getString(8)),
        r.employeeId(),
        r.machineId(),
        end.getEpochSecond(),
        start.getEpochSecond());
  }

  private void reject(String message) {
    throw new AssignmentConflictException(message, List.of(Map.of("message", message)), null, null);
  }
}
