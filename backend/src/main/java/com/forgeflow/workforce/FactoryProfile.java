package com.forgeflow.workforce;

import com.forgeflow.auth.FactoryAccess;
import com.forgeflow.concurrency.PlanningLockRepository;
import com.forgeflow.factorytime.FactoryTime;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FactoryProfile {
    private final JdbcTemplate jdbc;
    private final PlanningLockRepository lock;
    private final FactoryTime time;
    private final FactoryAccess access;

    public FactoryProfile(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryTime time, FactoryAccess access) {
        this.access = access;
        this.jdbc = jdbc;
        this.lock = lock;
        this.time = time;
    }

    record Input(String name, String address, String currency, String status, BigDecimal labourRate, BigDecimal machineRate, Integer remnantMinMm, BigDecimal salesApprovalLimit, Integer defaultOperationMinutes, BigDecimal purchaseApprovalLimit) {}
    record Revision(long revision, String name, String address, String currency, String status, BigDecimal labourRate, BigDecimal machineRate, int remnantMinMm, BigDecimal salesApprovalLimit, int defaultOperationMinutes, BigDecimal purchaseApprovalLimit, long effectiveEpoch, String actor) {}
    record Setup(Revision current, List<Revision> history, List<String> missing, int committedAssignments, String zone) {}
    public record OperatingContext(String currency, String status, int defaultOperationMinutes, BigDecimal salesApprovalLimit, BigDecimal purchaseApprovalLimit) {}

    public Long currentRevision() {
        return jdbc.queryForObject("SELECT MAX(revision) FROM factory_profile_revisions WHERE factory_id=1", Long.class);
    }

    public int remnantMinimum() {
        return jdbc.queryForObject("""
            SELECT COALESCE((SELECT remnant_min_mm FROM factory_profile_revisions
                WHERE factory_id=1 ORDER BY revision DESC FETCH FIRST 1 ROWS ONLY),1) FROM dual
            """, Integer.class);
    }

    public OperatingContext operatingContext() {
        return jdbc.query("""
            SELECT currency,operating_status,default_operation_minutes,sales_approval_limit,purchase_approval_limit FROM factory_profile_revisions
            WHERE factory_id=1 ORDER BY revision DESC FETCH FIRST 1 ROWS ONLY
            """, (row, index) -> new OperatingContext(row.getString(1), row.getString(2), row.getInt(3), row.getBigDecimal(4), row.getBigDecimal(5)))
            .stream().findFirst().orElse(new OperatingContext("INR", "LEGACY", 60, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    public void requireOpenForNewWork() {
        if ("ON_HOLD".equals(operatingContext().status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The factory is on hold for new work.");
    }

    Setup setup() {
        var history = jdbc.query("""
            SELECT revision,name,address,currency,operating_status,labour_rate,machine_rate,remnant_min_mm,sales_approval_limit,default_operation_minutes,purchase_approval_limit,effective_epoch,actor
            FROM factory_profile_revisions WHERE factory_id=1 ORDER BY revision DESC FETCH FIRST 50 ROWS ONLY
            """, (r, n) -> new Revision(r.getLong(1), r.getString(2), r.getString(3), r.getString(4),
                r.getString(5), r.getBigDecimal(6), r.getBigDecimal(7), r.getInt(8), r.getBigDecimal(9), r.getInt(10), r.getBigDecimal(11), r.getLong(12), r.getString(13)));
        var missing = missingResources();
        if (history.isEmpty()) missing.addFirst("Factory profile");
        return new Setup(history.isEmpty() ? null : history.getFirst(), history, List.copyOf(missing),
            count("SELECT COUNT(*) FROM assignments WHERE status IN ('ASSIGNED','IN_PROGRESS','PAUSED')"), time.zone());
    }

    @Transactional
    public Setup save(String actor, Input input) {
        String name = text(input.name(), 100, "Enter a factory name of up to 100 characters.");
        String address = text(input.address(), 250, "Enter an address of up to 250 characters.");
        String code = text(input.currency(), 3, "Enter a three-letter currency code.").toUpperCase(Locale.ROOT);
        var currency = Currency.getInstance(code);
        if (currency.getDefaultFractionDigits() != 2)
            throw new IllegalArgumentException("Select a currency with two decimal places.");
        if (!"ACTIVE".equals(input.status()) && !"ON_HOLD".equals(input.status()))
            throw new IllegalArgumentException("Select Active or On hold.");
        lock.lockFactory();
        var account = access.actor(actor);
        account.require(account.manager());
        var current = setup().current();
        var labour = amount(input.labourRate(), current == null ? BigDecimal.valueOf(600) : current.labourRate());
        var machine = amount(input.machineRate(), current == null ? BigDecimal.ZERO : current.machineRate());
        var purchaseLimit = amount(input.purchaseApprovalLimit(), current == null ? BigDecimal.ZERO : current.purchaseApprovalLimit());
        var salesLimit = amount(input.salesApprovalLimit(), current == null ? BigDecimal.ZERO : current.salesApprovalLimit());
        int remnant = input.remnantMinMm() == null ? current == null ? 1 : current.remnantMinMm() : input.remnantMinMm();
        int duration = input.defaultOperationMinutes() == null ? current == null ? 60 : current.defaultOperationMinutes() : input.defaultOperationMinutes();
        if (remnant < 1 || remnant > 1_000_000 || duration < 1 || duration > 1440)
            throw new IllegalArgumentException("Enter a remnant minimum of 1–1,000,000 mm and scheduling duration of 1–1440 minutes.");
        var missing = missingResources();
        if ("ACTIVE".equals(input.status()) && !missing.isEmpty())
            throw new IllegalArgumentException("Complete the factory setup: " + String.join(", ", missing) + ".");
        if (!operatingContext().currency().equals(code) && hasFinancialRecords())
            throw new IllegalArgumentException("The currency is locked once stock, quotes or financial records exist.");
        jdbc.update("""
            INSERT INTO factory_profile_revisions (factory_id,name,address,currency,operating_status,labour_rate,machine_rate,remnant_min_mm,sales_approval_limit,default_operation_minutes,purchase_approval_limit,effective_epoch,actor)
            VALUES (1,?,?,?,?,?,?,?,?,?,?,?,?)
            """, name, address, code, input.status(), labour, machine, remnant, salesLimit, duration, purchaseLimit, time.nowInstant().getEpochSecond(), actor);
        jdbc.update("INSERT INTO factory_audit (actor,action,subject,detail,recorded_at) VALUES (?,'FACTORY_PROFILE_UPDATED','Factory profile',?,?)",
            actor, input.status() + " / " + code, time.now());
        lock.incrementVersion();
        return setup();
    }

    private boolean hasFinancialRecords() {
        return count("SELECT COUNT(*) FROM stock_units") > 0
            || count("SELECT COUNT(*) FROM factory_orders WHERE selling_price IS NOT NULL") > 0
            || count("SELECT COUNT(*) FROM order_financial_records") > 0
            || count("SELECT COUNT(*) FROM production_runs") > 0;
    }

    private ArrayList<String> missingResources() {
        var missing = new ArrayList<String>();
        if (count("SELECT COUNT(*) FROM factory_departments") == 0) missing.add("Departments");
        if (count("SELECT COUNT(*) FROM employees") == 0) missing.add("Employees");
        if (count("SELECT COUNT(*) FROM factory_shifts") + count("SELECT COUNT(*) FROM factory_overnight_shifts") == 0) missing.add("Shifts");
        if (count("SELECT COUNT(*) FROM employees WHERE department='Cutting' AND skill='CUTTING'") == 0) missing.add("Qualified cutting employee");
        if (count("SELECT COUNT(*) FROM machines m JOIN factory_machine_capabilities c ON c.machine_id=m.id WHERE m.active=1 AND c.skill_code='CUTTING'") == 0) missing.add("Active cutting machine");
        return missing;
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private BigDecimal amount(BigDecimal input, BigDecimal fallback) {
        if (input == null) return fallback;
        if (input.signum() < 0 || input.scale() > 2 || input.compareTo(new BigDecimal("999999999.99")) > 0)
            throw new IllegalArgumentException("Rates and limits must be nonnegative with at most two decimal places.");
        return input;
    }

    private String text(String value, int max, String message) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw new IllegalArgumentException(message);
        return value.strip();
    }
}
