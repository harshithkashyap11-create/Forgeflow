package com.forgeflow.factory;

import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class RoutedProduction {
    record Cut(long orderId, String component, int length, int quantity) {}
    record PackedBar(long stockId, int tailMm, List<Cut> cuts) {}
    record Measurement(int reusableMm, int scrapMm, int lossMm, List<Cut> outputs) {}
    record MeasurementBar(long stockId, int stockLength, int plannedTailMm, List<Cut> expected, Measurement recorded) {}
    record MaterialWork(long batchId, int remnantMinimumMm, int kerfMm, List<MeasurementBar> bars) {}
    record Context(long batch, long order, String operation, String skill) {}
    private record Source(int length, BigDecimal cost, String material, String lot, String grade, String profile, String location) {}

    private static final java.util.Comparator<Cut> CUT_ORDER = java.util.Comparator.comparingLong(Cut::orderId)
        .thenComparing(Cut::component);

    private final FactoryStore store;
    private final AssignmentService assignments;
    private final ProductEnquiries orders;

    RoutedProduction(FactoryStore store, AssignmentService assignments, ProductEnquiries orders) {
        this.store = store;
        this.assignments = assignments;
        this.orders = orders;
    }

    // Called under the planning lock after approval has revalidated the captured version.
    void publish(String username, OrderSelection.Review review) {
        var assessment = review.assessment();
        long batch = review.id();
        int kerf = assessment.input().kerfMm();
        store.jdbc.update("INSERT INTO routed_batches (id,profile_revision,kerf_mm,material_status) VALUES (?,?,?,'RESERVED')",
            batch, store.profile.currentRevision(), kerf);
        var details = new LinkedHashMap<Long, ProductEnquiries.Detail>();
        var placementByCode = new LinkedHashMap<String, String>();
        int index = 0;
        for (var placement : assessment.schedule()) {
            var key = placement.workOrder().split("/", 2);
            long id = Long.parseLong(key[0]);
            if (!details.containsKey(id)) {
                details.put(id, orders.detail(id));
                state(store.jdbc.update("UPDATE factory_orders SET status='PLANNED' WHERE id=? AND status='APPROVED'", id) == 1,
                    "A product order is already planned or is no longer confirmed.");
                store.jdbc.update("INSERT INTO routed_batch_orders (batch_id,order_id) VALUES (?,?)", batch, id);
            }
            var operation = details.get(id).operations().stream().filter(step -> step.code().equals(key[1])).findFirst().orElseThrow();
            String code = "RO-" + batch + "-" + ++index;
            placementByCode.put(placement.workOrder(), code);
            store.jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,?,1)",
                code, "Order " + id + " / " + operation.code(), operation.skill());
            store.jdbc.update("INSERT INTO routed_jobs (work_order,batch_id,order_id,operation_code) VALUES (?,?,?,?)",
                code, batch, id, operation.code());
            assignments.create(new AssignmentRequest(code, placement.employeeId(), placement.machineId(),
                placement.start(), placement.end()), username);
        }
        var batchCutting = details.values().stream().flatMap(order -> order.operations().stream()
            .filter(step -> step.skill().equals("CUTTING")).map(step -> order.id() + "/" + step.code())).toList();
        for (var order : details.values()) for (var operation : order.operations()) {
            String code = placementByCode.get(order.id() + "/" + operation.code());
            var dependencies = new java.util.LinkedHashSet<String>();
            operation.dependsOn().forEach(predecessor -> dependencies.add(order.id() + "/" + predecessor));
            if (!operation.skill().equals("CUTTING")) dependencies.addAll(batchCutting);
            for (String predecessor : dependencies)
                store.jdbc.update("INSERT INTO routed_job_dependencies (work_order,predecessor) VALUES (?,?)",
                    code, placementByCode.get(predecessor));
        }
        for (var bar : assessment.packing()) {
            stockState(bar.stockId(), "AVAILABLE", "RESERVED");
            store.movement(bar.stockId(), null, "RESERVE", username);
            store.jdbc.update("INSERT INTO routed_batch_bars (batch_id,stock_id,planned_tail_mm) VALUES (?,?,?)",
                batch, bar.stockId(), bar.tailMm());
            for (var cut : bar.cuts())
                store.jdbc.update("""
                    INSERT INTO routed_batch_cuts (batch_id,stock_id,order_id,component_code,length_mm,quantity)
                    VALUES (?,?,?,?,?,?)
                    """, batch, bar.stockId(), cut.orderId(), cut.component(), cut.length(), cut.quantity());
        }
        store.audit(username, "ROUTED_PLAN_PUBLISHED", "Selection " + batch,
            assessment.schedule().size() + " routed operations with " + assessment.packing().size() + " secured stock units");
    }

    Context context(String workOrder) {
        return store.jdbc.query("""
            SELECT j.batch_id,j.order_id,j.operation_code,w.required_skill FROM routed_jobs j
            JOIN work_orders w ON w.code=j.work_order WHERE j.work_order=?
            """, (r, n) -> new Context(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4)), workOrder)
            .stream().findFirst().orElse(null);
    }

    void requireReady(Context context, String workOrder) {
        state(store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_job_dependencies d WHERE d.work_order=? AND NOT EXISTS
              (SELECT 1 FROM assignments a WHERE a.work_order=d.predecessor AND a.status='COMPLETED')
            """, Integer.class, workOrder) == 0, "Complete the predecessor operations before starting this job.");
        if (!context.skill().equals("CUTTING")) {
            String stockStatus = store.jdbc.queryForObject("SELECT material_status FROM routed_batches WHERE id=?",
                String.class, context.batch());
            state("CONSUMED".equals(stockStatus), "Reconcile this batch's cutting before starting downstream production.");
        }
    }

    List<Instruction> instructions(Context context) {
        return store.jdbc.query("""
            SELECT c.stock_id,c.order_id,c.quantity,c.length_mm,s.material,b.kerf_mm FROM routed_batch_cuts c
            JOIN stock_units s ON s.id=c.stock_id JOIN routed_batches b ON b.id=c.batch_id
            WHERE c.batch_id=? AND c.order_id=? ORDER BY c.stock_id,c.component_code
            """, (r, n) -> new Instruction(r.getLong(1), r.getLong(2), r.getInt(3), r.getInt(4), r.getString(5), r.getInt(6)),
            context.batch(), context.order());
    }

    MaterialWork materialWork(Context context) {
        int minimum = minimum(context.batch());
        int kerf = store.jdbc.queryForObject("SELECT kerf_mm FROM routed_batches WHERE id=?", Integer.class, context.batch());
        var bars = store.jdbc.query("""
            SELECT b.stock_id,s.length_mm,b.planned_tail_mm FROM routed_batch_bars b JOIN stock_units s ON s.id=b.stock_id
            WHERE b.batch_id=? ORDER BY b.stock_id
            """, (r, n) -> {
            long stockId = r.getLong(1);
            return new MeasurementBar(stockId,r.getInt(2),r.getInt(3),cuts(context.batch(),stockId,false),measurement(context.batch(),stockId));
        }, context.batch());
        return new MaterialWork(context.batch(),minimum,kerf,bars);
    }

    Measurement recordMeasurement(String user, Context context, long stockId, Measurement input) {
        if (!context.skill().equals("CUTTING")) throw new IllegalArgumentException("Only a cutting job can measure stock output.");
        if (input == null || input.outputs()==null || input.reusableMm()<0 || input.scrapMm()<0 || input.lossMm()<0)
            throw new IllegalArgumentException("Enter nonnegative measured material lengths and all output pieces.");
        var expected = cuts(context.batch(),stockId,false);
        if (input.outputs().stream().anyMatch(cut -> cut==null || cut.component()==null))
            throw new IllegalArgumentException("Identify each measured output by order and component.");
        var outputs = input.outputs().stream().sorted(CUT_ORDER).toList();
        state(!expected.isEmpty() && expected.equals(outputs),
            "Accepted measured output must match the required component lengths and quantities.");
        var recorded = measurement(context.batch(),stockId);
        var normalized = new Measurement(input.reusableMm(),input.scrapMm(),input.lossMm(),outputs);
        if (recorded != null) {
            state(recorded.equals(normalized),"This stock unit already has a different measured output.");
            return recorded;
        }
        int length = one(store.jdbc.queryForList("""
            SELECT s.length_mm FROM routed_batch_bars b JOIN stock_units s ON s.id=b.stock_id
            WHERE b.batch_id=? AND b.stock_id=? AND s.status='RESERVED'
            """,Integer.class,context.batch(),stockId),"Reserved production stock");
        long finished = outputs.stream().mapToLong(cut -> cut.length() * (long)cut.quantity()).sum();
        state(finished + input.reusableMm() + input.scrapMm() + input.lossMm() == length, "Measured output, scrap, remnant and cutting loss must conserve input length.");
        state(input.reusableMm()==0 || input.reusableMm()>=minimum(context.batch()), "Reusable length is below this batch's captured minimum.");
        store.jdbc.update("""
            INSERT INTO routed_bar_measurements (batch_id,stock_id,reusable_mm,scrap_mm,loss_mm,inspector,measured_at)
            VALUES (?,?,?,?,?,?,?)
            """,context.batch(),stockId,input.reusableMm(),input.scrapMm(),input.lossMm(),user,store.now());
        for (var cut : outputs)
            store.jdbc.update("""
                INSERT INTO routed_measured_cuts (batch_id,stock_id,order_id,component_code,length_mm,quantity)
                VALUES (?,?,?,?,?,?)
                """,context.batch(),stockId,cut.orderId(),cut.component(),cut.length(),cut.quantity());
        store.audit(user,"ROUTED_OUTPUT_MEASURED","Stock "+stockId,"Batch "+context.batch());
        store.lock.incrementVersion();
        return normalized;
    }

    private List<Cut> cuts(long batch, long stockId, boolean actual) {
        String table = actual ? "routed_measured_cuts" : "routed_batch_cuts";
        return store.jdbc.query("SELECT order_id,component_code,length_mm,quantity FROM " + table +
            " WHERE batch_id=? AND stock_id=? ORDER BY order_id,component_code",
            (r,n) -> new Cut(r.getLong(1),r.getString(2),r.getInt(3),r.getInt(4)),batch,stockId);
    }

    private Measurement measurement(long batch, long stockId) {
        return store.jdbc.query("""
            SELECT reusable_mm,scrap_mm,loss_mm FROM routed_bar_measurements WHERE batch_id=? AND stock_id=?
            """,(r,n) -> new Measurement(r.getInt(1),r.getInt(2),r.getInt(3),cuts(batch,stockId,true)),batch,stockId)
            .stream().findFirst().orElse(null);
    }

    private int minimum(long batch) {
        return store.jdbc.queryForObject("""
            SELECT COALESCE(p.remnant_min_mm,1) FROM routed_batches b
            LEFT JOIN factory_profile_revisions p ON p.revision=b.profile_revision WHERE b.id=?
            """, Integer.class, batch);
    }

    void completed(String username, Context context, String workOrder) {
        if (context.skill().equals("CUTTING") && remaining(context.batch(), null, true) == 0)
            consume(username, context.batch());
        if (remaining(context.batch(), context.order(), false) == 0) {
            store.jdbc.update("UPDATE factory_orders SET status='PRODUCED' WHERE id=? AND status='PLANNED'", context.order());
            store.audit(username,"ROUTED_ORDER_PRODUCED","Order "+context.order(),null);
        }
        store.jdbc.update("UPDATE work_orders SET material_ready=0 WHERE code=?", workOrder);
    }

    private int remaining(long batch, Long order, boolean cuttingOnly) {
        return store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_jobs j JOIN work_orders w ON w.code=j.work_order
            WHERE j.batch_id=? AND (? IS NULL OR j.order_id=?) AND (?=0 OR w.required_skill='CUTTING')
            AND NOT EXISTS (SELECT 1 FROM assignments a WHERE a.work_order=j.work_order AND a.status='COMPLETED')
            """, Integer.class, batch, order, order, cuttingOnly ? 1 : 0);
    }

    private void consume(String username, long batch) {
        state(store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_batch_bars b WHERE b.batch_id=? AND NOT EXISTS
              (SELECT 1 FROM routed_bar_measurements m WHERE m.batch_id=b.batch_id AND m.stock_id=b.stock_id)
            """,Integer.class,batch)==0,"Measure all reserved bars before completing the batch's cutting operations.");
        var costByOrder = new TreeMap<Long, BigDecimal>();
        long nextStockId = store.nextStock();
        var packed = store.jdbc.query("""
            SELECT stock_id,planned_tail_mm FROM routed_batch_bars WHERE batch_id=? ORDER BY stock_id
            """, (r, n) -> java.util.Map.entry(r.getLong(1), r.getInt(2)), batch);
        for (var bar : packed) {
            long stockId = bar.getKey();
            var measured = measurement(batch,stockId);
            int tail = measured.reusableMm();
            var source = one(store.jdbc.query("""
                SELECT length_mm,cost,material,origin_ref,grade,profile,location FROM stock_units WHERE id=?
                """, (r, n) -> new Source(r.getInt(1), r.getBigDecimal(2), r.getString(3), r.getString(4),
                r.getString(5), r.getString(6), r.getString(7)), stockId), "Reserved stock");
            long finished = measured.outputs().stream().mapToLong(cut -> (long) cut.length() * cut.quantity()).sum();
            state(finished + tail + measured.scrapMm() + measured.lossMm() == source.length(),
                "Routed cutting measurements do not conserve input length.");
            boolean reusable = tail > 0;
            BigDecimal tailValue = share(source.cost(), tail, source.length());
            stockState(stockId, "RESERVED", "CONSUMED");
            store.movement(stockId, null, "CONSUME", username);
            if (reusable) {
                long child = nextStockId++;
                store.jdbc.update("""
                    INSERT INTO stock_units (id,material,origin_ref,parent_id,length_mm,cost,status,grade,profile,location)
                    VALUES (?,?,?,?,?,?,'AVAILABLE',?,?,?)
                    """, child, source.material(), source.lot(), stockId, tail, tailValue, source.grade(), source.profile(), source.location());
                store.movement(child, null, "REMNANT", username);
            }
            if (measured.scrapMm() > 0) {
                store.jdbc.update("UPDATE routed_batch_bars SET scrap_mm=?,scrap_value=? WHERE batch_id=? AND stock_id=?",
                    measured.scrapMm(), share(source.cost(),measured.scrapMm(),source.length()), batch, stockId);
            }
            allocateMaterial(source.cost(), source.length(), tail, measured.outputs(), costByOrder);
        }
        costByOrder.forEach((order, cost) -> store.jdbc.update(
            "UPDATE routed_batch_orders SET actual_material_cost=? WHERE batch_id=? AND order_id=?", cost, batch, order));
        store.jdbc.update("UPDATE routed_batches SET material_status='CONSUMED' WHERE id=?", batch);
        store.audit(username, "ROUTED_MATERIAL_CONSUMED", "Selection " + batch, "Reconciled measured outputs, scrap, losses and reusable remnants.");
    }

    private void stockState(long id, String from, String to) {
        state(store.jdbc.update("""
            UPDATE stock_units SET status=? WHERE id=? AND status=?
            AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=stock_units.id)
            AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=stock_units.id)
            """, to, id, from) == 1, "Stock #" + id + " is no longer " + from.toLowerCase(java.util.Locale.ROOT) + ".");
    }

    static void allocateMaterial(BigDecimal sourceCost, int sourceLength, int reusableLength,
                                 List<Cut> cuts, java.util.Map<Long, BigDecimal> costByOrder) {
        long finished = cuts.stream().mapToLong(cut -> (long) cut.length() * cut.quantity()).sum();
        BigDecimal consumedCost = sourceCost.subtract(share(sourceCost, reusableLength, sourceLength));
        long cumulative = 0;
        BigDecimal allocated = BigDecimal.ZERO;
        for (var cut : cuts.stream().sorted(CUT_ORDER).toList()) {
            cumulative += (long) cut.length() * cut.quantity();
            BigDecimal throughCut = share(consumedCost, cumulative, finished);
            costByOrder.merge(cut.orderId(), throughCut.subtract(allocated), BigDecimal::add);
            allocated = throughCut;
        }
    }

    private static BigDecimal share(BigDecimal value, long numerator, long denominator) {
        return value.multiply(BigDecimal.valueOf(numerator)).divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }
}
