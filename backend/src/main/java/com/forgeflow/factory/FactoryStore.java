package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.auth.FactoryAccess;
import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import com.forgeflow.workforce.FactoryProfile;
import com.forgeflow.notifications.OperationNotifications;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import static com.forgeflow.factory.FactoryRecords.*;

@Component
class FactoryStore {
    final JdbcTemplate jdbc;
    final PlanningLockRepository lock;
    final FactoryAccess access;
    private final FactoryTime time;
    final FactoryProfile profile;
    final OperationNotifications notifications;

    FactoryStore(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryAccess access,
                 FactoryTime time, FactoryProfile profile, OperationNotifications notifications) {
        this.notifications = notifications;
        this.profile = profile;
        this.jdbc = jdbc;
        this.lock = lock;
        this.access = access;
        this.time = time;
    }

    Timestamp now() { return time.now(); }
    Instant nowInstant() { return time.nowInstant(); }
    String zone() { return time.zone(); }

    void audit(String actor, String action, String subject, String detail) {
        jdbc.update("INSERT INTO factory_audit (actor, action, subject, detail, recorded_at) VALUES (?,?,?,?,?)",
            actor, action, subject, detail, now());
        String kind = switch (action) {
            case "PRODUCT_QUOTE_CREATED", "PRODUCT_QUOTE_ACCEPTED", "PRODUCT_ORDER_CONFIRMED", "QUOTE_RECORDED" -> "ORDER";
            case "PURCHASE_REQUESTED", "PURCHASE_APPROVED", "PURCHASE_RECEIPT_RECORDED" -> "PROCUREMENT";
            case "QUALITY_RECORDED", "QUALITY_REWORK_COMPLETED" -> "DISPATCH";
            case "ROUTED_PLAN_PUBLISHED", "JOB_IN_PROGRESS", "DISRUPTION_REPORTED", "JOB_ISSUE_REPORTED" -> "PRODUCTION";
            case "ROUTED_ORDER_PRODUCED" -> "QUALITY";
            default -> null;
        };
        if (kind != null) notifications.route(kind, subject, action + ":" + subject + ":" + lock.version());
    }

    void movement(long stock, Long plan, String action, String actor) {
        jdbc.update("INSERT INTO stock_movements (stock_id, plan_id, action, actor, recorded_at) VALUES (?,?,?,?,?)",
            stock, plan, action, actor, now());
    }

    List<SchedulingStrategy.Employee> cuttingEmployees(FactoryCalendar calendar, LocalDateTime start, LocalDateTime end) {
        return planningEmployees(calendar, start, end, true);
    }

    List<SchedulingStrategy.Employee> planningEmployees(FactoryCalendar calendar, LocalDateTime start, LocalDateTime end, boolean cuttingOnly) {
        return jdbc.query("""
            SELECT e.id,e.skill,e.shift_start,e.shift_end FROM employees e WHERE (?=0 OR e.department='Cutting')
            AND NOT EXISTS (SELECT 1 FROM resource_disruptions d WHERE d.kind='EMPLOYEE' AND d.resource_id=e.id)
            ORDER BY e.id
            """, (r, n) -> {
            long id = r.getLong(1);
            String shiftStart = r.getString(3), shiftEnd = r.getString(4);
            return new SchedulingStrategy.Employee(id, calendar.qualifications(id, r.getString(2)),
                LocalTime.parse(shiftStart), LocalTime.parse(shiftEnd), calendar.breaks(shiftStart, shiftEnd),
                calendar.leaveDays(id, start.toLocalDate(), end.toLocalDate()));
        }, cuttingOnly ? 1 : 0);
    }

    List<SchedulingStrategy.Machine> planningMachines() {
        Map<Long, java.util.Set<String>> skills = new java.util.LinkedHashMap<>();
        jdbc.query("""
            SELECT m.id,c.skill_code FROM machines m JOIN factory_machine_capabilities c ON c.machine_id=m.id
            WHERE m.active=1 AND NOT EXISTS
                (SELECT 1 FROM resource_disruptions d WHERE d.kind='MACHINE' AND d.resource_id=m.id)
            ORDER BY m.id,c.skill_code
            """, rows -> {
                skills.computeIfAbsent(rows.getLong(1), id -> new java.util.LinkedHashSet<>()).add(rows.getString(2));
            });
        return skills.entrySet().stream().map(entry ->
            new SchedulingStrategy.Machine(entry.getKey(), java.util.Set.copyOf(entry.getValue()))).toList();
    }

    long nextOrder() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_orders", Long.class); }
    long nextPlan() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_plans", Long.class); }
    long nextStock() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM stock_units", Long.class); }

    List<Order> orders() {
        return jdbc.query("""
            SELECT id, customer, material, length_mm, quantity, COALESCE(lifecycle_status,status), selling_price, quoted_cost, dispatch_ref
            FROM factory_orders ORDER BY id DESC
            """, (r, n) -> new Order(r.getLong(1), r.getString(2), r.getString(3), r.getInt(4), r.getInt(5),
                r.getString(6), r.getBigDecimal(7), r.getBigDecimal(8), r.getString(9)));
    }

    Order order(long id) {
        return one(jdbc.query("""
            SELECT customer, material, length_mm, quantity, COALESCE(lifecycle_status,status), selling_price, quoted_cost, dispatch_ref
            FROM factory_orders WHERE id=?
            """, (r, n) -> new Order(id, r.getString(1), r.getString(2), r.getInt(3), r.getInt(4),
                r.getString(5), r.getBigDecimal(6), r.getBigDecimal(7), r.getString(8)), id), "Order");
    }

    Order requireOpenOrder(long id) {
        var order = order(id);
        state(!List.of("CANCELLED","CLOSED").contains(order.status()), "This order is cancelled or closed.");
        return order;
    }

    List<Stock> stock() {
        return jdbc.query("""
            SELECT s.id, s.material, s.origin_ref, s.parent_id, s.length_mm, s.cost, CASE WHEN r.stock_id IS NOT NULL THEN 'RETURNED' ELSE COALESCE(c.disposition,s.status) END,s.grade,s.profile,s.location FROM stock_units s LEFT JOIN stock_returns r ON r.stock_id=s.id LEFT JOIN stock_controls c ON c.stock_id=s.id ORDER BY s.id DESC
            """, (r, n) -> new Stock(r.getLong(1), r.getString(2), r.getString(3), r.getObject(4, Long.class),
                r.getInt(5), r.getBigDecimal(6), r.getString(7), r.getString(8), r.getString(9), r.getString(10)));
    }

    List<StockCutting.Unit> available(String material) {
        return jdbc.query("""
            SELECT id, length_mm, parent_id FROM stock_units s WHERE material=? AND status='AVAILABLE' AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=s.id) AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=s.id) ORDER BY id
            """, (r, n) -> new StockCutting.Unit(r.getLong(1), r.getInt(2), r.getObject(3) != null), material);
    }

    record PricedStock(StockCutting.Unit unit, BigDecimal cost) {}

    List<StockCutting.Unit> available(String material, String grade, String profile) {
        return pricedStock(material, grade, profile).stream().map(PricedStock::unit).toList();
    }

    List<PricedStock> pricedStock(String material, String grade, String profile) {
        return jdbc.query("""
            SELECT id,length_mm,parent_id,cost FROM stock_units s WHERE material=? AND grade=? AND profile=?
            AND status='AVAILABLE' AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=s.id)
            AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=s.id) ORDER BY id
            """, (r, n) -> new PricedStock(new StockCutting.Unit(r.getLong(1), r.getInt(2), r.getObject(3) != null),
                r.getBigDecimal(4)), material, grade, profile);
    }

    PlanHeader header(long id) {
        return one(jdbc.query("""
            SELECT status, strategy, saved_version, kerf_mm, work_order FROM factory_plans WHERE id=?
            """, (r, n) -> new PlanHeader(id, r.getString(1), r.getString(2), r.getLong(3), r.getInt(4),
                r.getString(5)), id), "Cutting plan");
    }

    List<PlanView> plans() { return readPlans(0); }

    PlanView plan(long id) {
        if (id <= 0) throw new IllegalArgumentException("Choose a valid cutting plan.");
        return one(readPlans(id), "Cutting plan");
    }

    private List<PlanView> readPlans(long id) {
        record Header(PlanHeader plan, int minimum) {}
        var headers = jdbc.query("""
            SELECT p.id,p.status,p.strategy,p.saved_version,p.kerf_mm,p.work_order,COALESCE(c.remnant_min_mm,1)
            FROM factory_plans p LEFT JOIN factory_profile_revisions c ON c.revision=p.profile_revision
            WHERE (?=0 OR p.id=?) ORDER BY p.id DESC
            """, (r,n) -> new Header(new PlanHeader(r.getLong(1),r.getString(2),r.getString(3),r.getLong(4),
                r.getInt(5),r.getString(6)),r.getInt(7)),id,id);
        if (headers.isEmpty()) return List.of();
        var orders = new java.util.HashMap<Long,List<Long>>();
        jdbc.query("SELECT plan_id,order_id FROM plan_orders WHERE (?=0 OR plan_id=?) ORDER BY order_id",r->{
            orders.computeIfAbsent(r.getLong(1),ignored->new java.util.ArrayList<>()).add(r.getLong(2));
        },id,id);
        record BarKey(long plan,long stock) {}
        var cuts = new java.util.HashMap<BarKey,Map<Long,Integer>>();
        jdbc.query("SELECT plan_id,stock_id,order_id,quantity FROM plan_cuts WHERE (?=0 OR plan_id=?)",r->{
            var key=new BarKey(r.getLong(1),r.getLong(2));
            cuts.computeIfAbsent(key,ignored->new java.util.TreeMap<>()).put(r.getLong(3),r.getInt(4));
        },id,id);
        var bars = new java.util.HashMap<Long,List<StockCutting.Bar>>();
        jdbc.query("""
            SELECT b.plan_id,b.stock_id,s.length_mm,b.remnant_mm FROM plan_bars b
            JOIN stock_units s ON s.id=b.stock_id WHERE (?=0 OR b.plan_id=?) ORDER BY b.stock_id
            """,r->{
            var key=new BarKey(r.getLong(1),r.getLong(2));
            bars.computeIfAbsent(key.plan(),ignored->new java.util.ArrayList<>()).add(
                new StockCutting.Bar(key.stock(),r.getInt(3),r.getInt(4),cuts.getOrDefault(key,Map.of())));
        },id,id);
        return headers.stream().map(header->new PlanView(header.plan(),
            List.copyOf(orders.getOrDefault(header.plan().id(),List.of())),
            List.copyOf(bars.getOrDefault(header.plan().id(),List.of())),header.minimum())).toList();
    }

    private static final String JOB_WITH_TIMING = """
        SELECT a.id,a.work_order,a.employee_id,a.machine_id,a.scheduled_start,a.scheduled_end,a.status,j.operation_code,w.required_skill,
            a.start_epoch,a.end_epoch,t.started,t.paused,t.resumed,t.finished
        FROM assignments a JOIN employees e ON e.id=a.employee_id JOIN work_orders w ON w.code=a.work_order
        LEFT JOIN routed_jobs j ON j.work_order=a.work_order
        LEFT JOIN (
            SELECT assignment_id,MIN(CASE WHEN action='PRODUCTION_START' THEN event_epoch END) AS started,
                MAX(CASE WHEN action='PAUSED' THEN event_epoch END) AS paused,
                MAX(CASE WHEN action='PRODUCTION_RESUME' THEN event_epoch END) AS resumed,
                MAX(CASE WHEN action='COMPLETED' THEN event_epoch END) AS finished
            FROM assignment_audit WHERE event_epoch IS NOT NULL GROUP BY assignment_id
        ) t ON t.assignment_id=a.id
        """;

    Job job(long id) {
        var now = nowInstant();
        return one(jdbc.query(JOB_WITH_TIMING + " WHERE a.id=?", (row, n) -> timedJob(row, now), id), "Assignment");
    }

    List<Job> productionJobs(FactoryAccess.Actor actor) {
        var now = nowInstant();
        return jdbc.query(JOB_WITH_TIMING + """
            WHERE (EXISTS (SELECT 1 FROM factory_plans p WHERE p.work_order=a.work_order) OR j.work_order IS NOT NULL)
            AND (a.employee_id=? OR ?=1 OR (?=1 AND e.department='Cutting')) ORDER BY a.id DESC
            """, (row, n) -> timedJob(row, now), actor.employeeId(), actor.manager() ? 1 : 0, actor.cutting() ? 1 : 0);
    }

    private Job timedJob(java.sql.ResultSet row, Instant now) throws java.sql.SQLException {
        String status = row.getString(7);
        Instant from = eventInstant(row, 10), to = eventInstant(row, 11), finished = eventInstant(row, 15);
        boolean active = "IN_PROGRESS".equals(status) || "PAUSED".equals(status);
        boolean overrun = to != null && (finished != null ? finished.isAfter(to) : active && !now.isBefore(to));
        var timing = new JobTiming(from, to, eventInstant(row, 12), eventInstant(row, 13), eventInstant(row, 14), finished, overrun);
        return new Job(row.getLong(1), row.getString(2), row.getLong(3), row.getLong(4),
            row.getObject(5, LocalDateTime.class), row.getObject(6, LocalDateTime.class), status, row.getString(8), row.getString(9), timing);
    }

    private Instant eventInstant(java.sql.ResultSet row, int column) throws java.sql.SQLException {
        Long epoch = row.getObject(column, Long.class);
        return epoch == null ? null : Instant.ofEpochSecond(epoch);
    }

    void routedStockState(long id, String from, String to) {
        state(jdbc.update("""
            UPDATE stock_units SET status=? WHERE id=? AND status=?
            AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=stock_units.id)
            AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=stock_units.id)
            """, to, id, from) == 1, "Stock #" + id + " is no longer " + from.toLowerCase(java.util.Locale.ROOT) + ".");
    }

    static <T> T one(List<T> rows, String label) {
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " was not found.");
        return rows.getFirst();
    }

    static void state(boolean allowed, String message) {
        if (!allowed) throw new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    static String text(String value, int limit, String label) {
        if (value == null || value.isBlank() || value.strip().length() > limit) {
            throw new IllegalArgumentException("Enter " + label + " (up to " + limit + " characters).");
        }
        return value.strip();
    }

    static String material(String value) { return text(value, 40, "a material code").toUpperCase(Locale.ROOT); }

    static BigDecimal money(BigDecimal amount) {
        if (amount == null || amount.signum() < 0 || amount.scale() > 2
                || amount.compareTo(new BigDecimal("999999999.99")) > 0) {
            throw new IllegalArgumentException("Use a nonnegative amount up to 999,999,999.99 with at most two decimal places.");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}
