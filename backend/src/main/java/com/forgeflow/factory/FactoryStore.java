package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.auth.FactoryAccess;
import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import com.forgeflow.workforce.FactoryProfile;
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

    FactoryStore(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryAccess access,
                 FactoryTime time, FactoryProfile profile) {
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

    long nextOrder() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_orders", Long.class); }
    long nextPlan() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_plans", Long.class); }
    long nextStock() { return jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM stock_units", Long.class); }

    List<Order> orders() {
        return jdbc.query("""
            SELECT id, customer, material, length_mm, quantity, status, selling_price, quoted_cost, dispatch_ref
            FROM factory_orders ORDER BY id DESC
            """, (r, n) -> new Order(r.getLong(1), r.getString(2), r.getString(3), r.getInt(4), r.getInt(5),
                r.getString(6), r.getBigDecimal(7), r.getBigDecimal(8), r.getString(9)));
    }

    Order order(long id) {
        return one(jdbc.query("""
            SELECT customer, material, length_mm, quantity, status, selling_price, quoted_cost, dispatch_ref
            FROM factory_orders WHERE id=?
            """, (r, n) -> new Order(id, r.getString(1), r.getString(2), r.getInt(3), r.getInt(4),
                r.getString(5), r.getBigDecimal(6), r.getBigDecimal(7), r.getString(8)), id), "Order");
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

    List<StockCutting.Unit> available(String material, String grade, String profile) {
        return jdbc.query("""
            SELECT id,length_mm,parent_id FROM stock_units s WHERE material=? AND grade=? AND profile=?
            AND status='AVAILABLE' AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=s.id)
            AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=s.id) ORDER BY id
            """, (r, n) -> new StockCutting.Unit(r.getLong(1), r.getInt(2), r.getObject(3) != null), material, grade, profile);
    }

    PlanHeader header(long id) {
        return one(jdbc.query("""
            SELECT status, strategy, saved_version, kerf_mm, work_order FROM factory_plans WHERE id=?
            """, (r, n) -> new PlanHeader(id, r.getString(1), r.getString(2), r.getLong(3), r.getInt(4),
                r.getString(5)), id), "Cutting plan");
    }

    PlanView plan(long id) {
        var header = header(id);
        var orders = jdbc.queryForList("SELECT order_id FROM plan_orders WHERE plan_id=? ORDER BY order_id", Long.class, id);
        Map<Long, Map<Long, Integer>> cuts = new java.util.HashMap<>();
        jdbc.query("SELECT stock_id, order_id, quantity FROM plan_cuts WHERE plan_id=?", r -> {
            cuts.computeIfAbsent(r.getLong(1), ignored -> new java.util.TreeMap<>()).put(r.getLong(2), r.getInt(3));
        }, id);
        var bars = jdbc.query("""
            SELECT b.stock_id, s.length_mm, b.remnant_mm FROM plan_bars b
            JOIN stock_units s ON s.id=b.stock_id WHERE b.plan_id=? ORDER BY b.stock_id
            """, (r, n) -> new StockCutting.Bar(r.getLong(1), r.getInt(2), r.getInt(3), cuts.get(r.getLong(1))), id);
        int remnantMinimum = jdbc.queryForObject("""
            SELECT COALESCE(c.remnant_min_mm,1) FROM factory_plans p
            LEFT JOIN factory_profile_revisions c ON c.revision=p.profile_revision WHERE p.id=?
            """, Integer.class, id);
        return new PlanView(header, orders, bars, remnantMinimum);
    }

    Job job(long id) {
        return one(jdbc.query("""
            SELECT id, work_order, employee_id, machine_id, scheduled_start, scheduled_end, status
            FROM assignments WHERE id=?
            """, (r, n) -> new Job(r.getLong(1), r.getString(2), r.getLong(3), r.getLong(4),
                r.getTimestamp(5).toLocalDateTime(), r.getTimestamp(6).toLocalDateTime(), r.getString(7)), id), "Assignment");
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
