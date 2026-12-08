package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class InventoryPlanningService {
    private final FactoryStore store;
    private final StockCutting cutter = new StockCutting();

    InventoryPlanningService(FactoryStore store) { this.store = store; }

    @Transactional
    public Map<String, Object> receive(String username, Receipt input) {
        if (input.receiptReference() != null && input.receiptReference().strip().startsWith("PO/"))
            throw new IllegalArgumentException("Use the purchase-order receipt entry point for this operation.");
        return receiveStock(username, input);
    }

    // The procurement service invokes this method while holding the same planning lock in its transaction.
    Map<String, Object> receiveStock(String username, Receipt input) {
        String material = material(input.material());
        String origin = text(input.origin(), 100, "a receipt or lot reference");
        BigDecimal cost = money(input.unitCost());
        String grade = optionalSpecification(input.grade(), 40, "a grade");
        String profile = optionalSpecification(input.profile(), 60, "a profile");
        String location = optionalSpecification(input.location(), 100, "a location");
        if ((grade == null) != (profile == null))
            throw new IllegalArgumentException("Specify both grade and profile together.");
        if (input.lengthMm() < 1 || input.lengthMm() > 1_000_000 || input.units() < 1 || input.units() > 200)
            throw new IllegalArgumentException("Receive 1–200 units of 1–1,000,000 mm each.");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Inventory"));
        String reference = text(input.receiptReference(), 100, "a unique receipt operation reference");
        var existing = store.jdbc.queryForList("""
            SELECT material, origin_ref, length_mm, units, unit_cost, first_stock_id, grade, profile, location
            FROM material_receipts WHERE receipt_ref=?
            """, reference);
        if (!existing.isEmpty()) {
            var row = existing.getFirst();
            state(material.equals(row.get("MATERIAL")) && origin.equals(row.get("ORIGIN_REF"))
                && ((Number) row.get("LENGTH_MM")).intValue() == input.lengthMm()
                && ((Number) row.get("UNITS")).intValue() == input.units()
                && cost.compareTo((BigDecimal) row.get("UNIT_COST")) == 0
                && java.util.Objects.equals(grade, row.get("GRADE"))
                && java.util.Objects.equals(profile, row.get("PROFILE"))
                && java.util.Objects.equals(location, row.get("LOCATION")),
                "This receipt reference was already used for different material details.");
            return Map.of("firstStockId", ((Number) row.get("FIRST_STOCK_ID")).longValue(), "units", input.units());
        }
        long first = store.nextStock();
        for (long id = first; id < first + input.units(); id++) {
            store.jdbc.update("""
                INSERT INTO stock_units (id,material,origin_ref,length_mm,cost,status,grade,profile,location) VALUES (?,?,?,?,?,'AVAILABLE',?,?,?)
                """, id, material, origin, input.lengthMm(), cost, grade, profile, location);
            store.movement(id, null, "RECEIPT", username);
        }
        store.jdbc.update("""
            INSERT INTO material_receipts (receipt_ref,material,origin_ref,length_mm,units,unit_cost,first_stock_id,grade,profile,location)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, reference, material, origin, input.lengthMm(), input.units(), cost, first, grade, profile, location);
        store.audit(username, "MATERIAL_RECEIVED", origin, input.units() + " units of " + material + ", starting with " + first);
        store.lock.incrementVersion();
        return Map.of("firstStockId", first, "units", input.units());
    }

    @Transactional
    public Map<String, String> control(String username, long stockId, StockControl input) {
        String reason = text(input.reason(), 250, "an adjustment reason");
        String action = text(input.action(), 20, "a stock adjustment");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Inventory") && (!action.equals("SCRAP") || actor.manager()));
        var state = one(store.jdbc.queryForList("""
            SELECT COALESCE(c.disposition,s.status) FROM stock_units s LEFT JOIN stock_controls c ON c.stock_id=s.id
            WHERE s.id=? AND s.status='AVAILABLE' AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=s.id)
            """, String.class, stockId), "Available stock");
        String next = switch (action) {
            case "ISSUE" -> {
                state(state.equals("AVAILABLE"), "Only available stock can be issued.");
                yield "ISSUED";
            }
            case "QUARANTINE" -> {
                state(state.equals("AVAILABLE") || state.equals("ISSUED"), "Choose available or issued stock.");
                yield "QUARANTINED";
            }
            case "RELEASE" -> {
                state(state.equals("ISSUED") || state.equals("QUARANTINED"), "Choose issued or quarantined stock.");
                yield "AVAILABLE";
            }
            case "SCRAP" -> {
                state(state.equals("QUARANTINED"), "Quarantine stock before scrapping it.");
                yield "SCRAPPED";
            }
            default -> throw new IllegalArgumentException("Choose a valid stock adjustment.");
        };
        store.jdbc.update("DELETE FROM stock_controls WHERE stock_id=?", stockId);
        if (!next.equals("AVAILABLE"))
            store.jdbc.update("INSERT INTO stock_controls (stock_id,disposition) VALUES (?,?)", stockId, next);
        store.jdbc.update("""
            INSERT INTO stock_control_history (stock_id,prior_disposition,new_disposition,reason,actor,recorded_at)
            VALUES (?,?,?,?,?,?)
            """, stockId, state, next, reason, username, store.now());
        store.audit(username, "STOCK_" + next, "Stock " + stockId, reason);
        store.lock.incrementVersion();
        return Map.of("status", next);
    }

    List<Map<String, Object>> controlHistory(String username, long stockId) {
        var actor = store.access.actor(username);
        actor.require(actor.operations("Inventory") || actor.executive());
        return store.jdbc.queryForList("""
            SELECT id,prior_disposition,new_disposition,reason,actor,recorded_at FROM stock_control_history
            WHERE stock_id=? ORDER BY id DESC
            """, stockId);
    }

    @Transactional
    public Map<String, Long> returnToSupplier(String username, long stockId, StockReturn input) {
        String reference = text(input.reference(), 100, "a unique supplier return reference");
        String reason = text(input.reason(), 250, "a return reason");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Inventory"));
        var units = store.jdbc.queryForList("SELECT status,parent_id,length_mm,cost,origin_ref FROM stock_units WHERE id=?", stockId);
        state(!units.isEmpty(), "Stock unit was not found.");
        var unit = units.getFirst();
        state("AVAILABLE".equals(unit.get("STATUS")) && unit.get("PARENT_ID") == null,
            "Only an available, intact original receipt can be returned to the supplier.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM stock_controls WHERE stock_id=?", Integer.class, stockId) == 0,
            "Release controlled stock before returning it to the supplier.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM stock_returns WHERE stock_id=? OR return_ref=?", Integer.class, stockId, reference) == 0,
            "Stock or return reference has already been returned.");
        store.jdbc.update("INSERT INTO stock_returns (stock_id,return_ref,reason,actor,recorded_at) VALUES (?,?,?,?,?)", stockId, reference, reason, username, store.now());
        store.audit(username, "STOCK_RETURNED", "Stock " + stockId, reference + ": " + reason);
        store.lock.incrementVersion();
        return Map.of("stockId", stockId);
    }

    public PlanningInput input(Proposal request) { return input(request, null); }

    PlanningInput input(Proposal request, PlanView current) {
        if (request == null || request.orderIds() == null || request.orderIds().isEmpty()
                || request.orderIds().size() > 200 || request.orderIds().stream().anyMatch(java.util.Objects::isNull)
                || new HashSet<>(request.orderIds()).size() != request.orderIds().size()) {
            throw new IllegalArgumentException("Select 1–200 distinct approved orders.");
        }
        long version = store.lock.version();
        var orders = request.orderIds().stream().sorted().map(store::order).toList();
        var productOrders = new java.util.HashSet<>(store.jdbc.queryForList("SELECT order_id FROM product_order_specs", Long.class));
        state(orders.stream().noneMatch(order -> productOrders.contains(order.id())),
            "Product orders require their complete BOM and manufacturing route.");
        String material = orders.getFirst().material();
        if (current != null) {
            state(current.orders().equals(orders.stream().map(Order::id).toList()),
                "Choose the same orders as the saved plan.");
        }
        boolean committed = current != null && List.of("APPROVED", "PUBLISHED").contains(current.plan().status());
        String requiredStatus = committed ? "PLANNED" : "APPROVED";
        state(orders.stream().allMatch(order -> requiredStatus.equals(order.status()) && material.equals(order.material())),
            "Select compatible orders available for this scenario or proposal.");
        var stock = new ArrayList<>(store.available(material));
        if (committed) {
            stock.addAll(store.jdbc.query("""
                SELECT s.id,s.length_mm,s.parent_id FROM stock_units s
                JOIN plan_bars b ON b.stock_id=s.id WHERE b.plan_id=? AND s.status='RESERVED' ORDER BY s.id
                """, (r, i) -> new StockCutting.Unit(r.getLong(1), r.getInt(2), r.getObject(3) != null),
                current.plan().id()));
        }
        state(version == store.lock.version(), "Factory state changed while reading inputs. Try again.");
        return new PlanningInput(version, orders, stock);
    }

    public StockCutting.Plan calculate(Proposal request, PlanningInput input, Long excludedStock) {
        var demand = input.orders().stream().map(o -> new StockCutting.Demand(o.id(), o.lengthMm(), o.quantity())).toList();
        var stock = input.stock().stream().filter(s -> excludedStock == null || s.id() != excludedStock).toList();
        return cutter.plan(stock, demand, request.kerfMm(), request.strategy());
    }

    @Transactional
    public PlanView save(String username, Proposal request, PlanningInput input, StockCutting.Plan plan) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        store.profile.requireOpenForNewWork();
        state(input.version() == store.lock.version(), "Stock or planning data changed. Generate a fresh proposal.");
        long id = store.nextPlan();
        store.jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,profile_revision) VALUES (?,'PROPOSED',?,?,?,?)",
            id, plan.searchStatus() == StockCutting.SearchStatus.EXACT_FALLBACK_FEASIBLE ? "EXACT_FALLBACK" : request.strategy().name(), input.version(), request.kerfMm(), store.profile.currentRevision());
        for (var order : input.orders())
            store.jdbc.update("INSERT INTO plan_orders (plan_id,order_id) VALUES (?,?)", id, order.id());
        for (var bar : plan.bars()) {
            store.jdbc.update("INSERT INTO plan_bars VALUES (?,?,?)", id, bar.stockId(), bar.remaining());
            bar.cuts().forEach((order, quantity) -> store.jdbc.update("INSERT INTO plan_cuts VALUES (?,?,?,?)",
                id, bar.stockId(), order, quantity));
        }
        store.audit(username, "PLAN_PROPOSED", "Plan " + id, plan.bars().size() + " stock units, " + plan.pieces() + " pieces");
        return store.plan(id);
    }

    @Transactional
    public PlanView approve(String username, long id) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        store.profile.requireOpenForNewWork();
        var view = store.plan(id);
        state("PROPOSED".equals(view.plan().status()), "Only a proposed plan may be approved.");
        state(view.plan().savedVersion() == store.lock.version(), "This proposal is stale. Generate a fresh proposal.");
        for (long order : view.orders()) {
            state(store.jdbc.update("UPDATE factory_orders SET status='PLANNED' WHERE id=? AND status='APPROVED' AND lifecycle_status IS NULL", order) == 1,
                "An order is already planned or is no longer approved.");
        }
        for (var bar : view.bars()) {
            setStock(bar.stockId(), "AVAILABLE", "RESERVED");
            store.movement(bar.stockId(), id, "RESERVE", username);
        }
        change(username, id, "APPROVED", null);
        return store.plan(id);
    }

    @Transactional
    public PlanView publish(String username, long id) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        state("APPROVED".equals(store.header(id).status()), "Approve and reserve the plan before publishing.");
        String code = "PLAN-" + id;
        store.jdbc.update("INSERT INTO work_orders VALUES (?,?,'CUTTING',1)", code, "Production for cutting plan " + id);
        store.jdbc.update("UPDATE factory_plans SET work_order=? WHERE id=?", code, id);
        change(username, id, "PUBLISHED", code);
        return store.plan(id);
    }

    @Transactional
    public PlanView cancel(String username, long id, Reason input) {
        String reason = text(input.reason(), 250, "a cancellation reason");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        var view = store.plan(id);
        var plan = view.plan();
        state(List.of("PROPOSED", "APPROVED", "PUBLISHED").contains(plan.status()), "This plan can no longer be cancelled.");
        if ("PUBLISHED".equals(plan.status())) {
            var activities = store.jdbc.queryForList("""
                SELECT id FROM assignments WHERE work_order=? AND status IN ('IN_PROGRESS','PAUSED','COMPLETED')
                """, Long.class, plan.workOrder());
            state(activities.isEmpty(), "Started or completed production cannot be cancelled.");
            for (long job : store.jdbc.queryForList("SELECT id FROM assignments WHERE work_order=? AND status='ASSIGNED'",
                Long.class, plan.workOrder())) {
                store.jdbc.update("UPDATE assignments SET status='CANCELLED' WHERE id=?", job);
                store.jdbc.update("INSERT INTO assignment_audit (assignment_id,work_order,actor,action,recorded_at) VALUES (?,?,?,'PLAN_CANCELLED',?)",
                    job, plan.workOrder(), username, store.now());
            }
            store.jdbc.update("UPDATE work_orders SET material_ready=0 WHERE code=?", plan.workOrder());
        }
        if (!"PROPOSED".equals(plan.status())) {
            for (var bar : view.bars()) {
                setStock(bar.stockId(), "RESERVED", "AVAILABLE");
                store.movement(bar.stockId(), id, "RELEASE", username);
            }
            for (long order : view.orders()) {
                store.jdbc.update("UPDATE factory_orders SET status='APPROVED' WHERE id=? AND status='PLANNED'", order);
            }
        }
        change(username, id, "CANCELLED", reason);
        return store.plan(id);
    }

    // Invoked only inside the execution transaction, after taking the factory lock.
    void consume(String username, String workOrder) {
        long id = one(store.jdbc.queryForList("SELECT id FROM factory_plans WHERE work_order=?", Long.class, workOrder),
            "Published cutting plan");
        var view = store.plan(id);
        state("PUBLISHED".equals(view.plan().status()), "The plan is no longer available for production.");
        Map<Long, Order> orders = new TreeMap<>();
        view.orders().forEach(orderId -> orders.put(orderId, store.order(orderId)));
        Map<Long, BigDecimal> totals = new TreeMap<>();
        long nextStock = store.nextStock();
        for (var bar : view.bars()) {
            var stock = one(store.jdbc.query("SELECT material,origin_ref,cost,grade,profile,location FROM stock_units WHERE id=?",
                (r, i) -> new MaterialLot(r.getString(1), r.getString(2), r.getBigDecimal(3), r.getString(4), r.getString(5), r.getString(6)), bar.stockId()), "Stock unit");
            boolean reusable = bar.remaining() >= view.remnantMinimumMm();
            BigDecimal tailValue = portion(stock.cost(), bar.remaining(), bar.stockLength());
            setStock(bar.stockId(), "RESERVED", "CONSUMED");
            store.movement(bar.stockId(), id, "CONSUME", username);
            if (reusable) {
                long newId = nextStock++;
                store.jdbc.update("""
                    INSERT INTO stock_units (id,material,origin_ref,parent_id,length_mm,cost,status,grade,profile,location)
                    VALUES (?,?,?,?,?,?,'AVAILABLE',?,?,?)
                    """, newId, stock.material(), stock.origin(), bar.stockId(), bar.remaining(), tailValue, stock.grade(), stock.profile(), stock.location());
                store.movement(newId, id, "REMNANT", username);
            } else if (bar.remaining() > 0) {
                store.jdbc.update("INSERT INTO cutting_scrap (plan_id,stock_id,length_mm,material_value) VALUES (?,?,?,?)",
                    id, bar.stockId(), bar.remaining(), tailValue);
            }
            long used = bar.stockLength() - bar.remaining();
            long cumulative = 0;
            BigDecimal allocated = BigDecimal.ZERO;
            BigDecimal consumed = reusable ? stock.cost().subtract(tailValue) : stock.cost();
            for (var cut : new TreeMap<>(bar.cuts()).entrySet()) {
                cumulative += (long) (orders.get(cut.getKey()).lengthMm() + view.plan().kerfMm()) * cut.getValue();
                BigDecimal target = portion(consumed, cumulative, used);
                totals.merge(cut.getKey(), target.subtract(allocated), BigDecimal::add);
                allocated = target;
            }
            state(cumulative == used, "Plan length does not reconcile with the material issued.");
        }
        totals.forEach((order, cost) -> {
            store.jdbc.update("UPDATE plan_orders SET actual_material_cost=? WHERE plan_id=? AND order_id=?", cost, id, order);
            store.jdbc.update("UPDATE factory_orders SET status='PRODUCED' WHERE id=?", order);
        });
        store.jdbc.update("UPDATE work_orders SET material_ready=0 WHERE code=?", workOrder);
        change(username, id, "CONSUMED", workOrder);
    }

    private record MaterialLot(String material, String origin, BigDecimal cost, String grade, String profile, String location) {}

    private String optionalSpecification(String value, int length, String label) {
        return value == null || value.isBlank() ? null : text(value, length, label).toUpperCase(java.util.Locale.ROOT);
    }

    private BigDecimal portion(BigDecimal cost, long numerator, long denominator) {
        return cost.multiply(BigDecimal.valueOf(numerator)).divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private void setStock(long id, String before, String after) {
        state(store.jdbc.update("UPDATE stock_units SET status=? WHERE id=? AND status=? AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=stock_units.id) AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=stock_units.id)", after, id, before) == 1,
            "Stock unit " + id + " is no longer " + before.toLowerCase(java.util.Locale.ROOT) + ".");
    }

    private void change(String actor, long id, String status, String detail) {
        store.jdbc.update("UPDATE factory_plans SET status=? WHERE id=?", status, id);
        store.audit(actor, "PLAN_" + status, "Plan " + id, detail);
        store.lock.incrementVersion();
    }
}
