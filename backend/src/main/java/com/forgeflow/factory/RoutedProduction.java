package com.forgeflow.factory;

import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
    record RejectedCut(long orderId, String component, int length, int quantity, String reason) {}
    record Measurement(int reusableMm, int scrapMm, int lossMm, List<Cut> outputs, List<RejectedCut> rejected) {}
    private record CutKey(long orderId, String component) {}
    record MeasurementBar(long stockId, int stockLength, int plannedTailMm, List<Cut> expected, Measurement recorded) {}
    record MaterialWork(long batchId, int remnantMinimumMm, int kerfMm, List<MeasurementBar> bars,
                        List<RoutedReplacements.Need> replacementNeeds) {}
    record Context(long batch, long order, String operation, String skill) {}
    private record Source(int length, BigDecimal cost, String material, String lot, String grade, String profile, String location) {}

    private static final java.util.Comparator<Cut> CUT_ORDER = java.util.Comparator.comparingLong(Cut::orderId)
        .thenComparing(Cut::component);

    private final FactoryStore store;
    private final AssignmentService assignments;
    private final ProductEnquiries orders;
    private final RoutedReplacements replacements;

    RoutedProduction(FactoryStore store, AssignmentService assignments, ProductEnquiries orders, RoutedReplacements replacements) {
        this.store = store;
        this.assignments = assignments;
        this.orders = orders;
        this.replacements = replacements;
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
        var batchCutting = RoutedOperationDependencies.cuttingKeys(details.values());
        for (var order : details.values()) for (var operation : order.operations()) {
            String code = placementByCode.get(RoutedOperationDependencies.key(order.id(), operation.code()));
            var dependencies = RoutedOperationDependencies.predecessors(order.id(), operation, batchCutting);
            for (String predecessor : dependencies)
                store.jdbc.update("INSERT INTO routed_job_dependencies (work_order,predecessor) VALUES (?,?)",
                    code, placementByCode.get(predecessor));
        }
        for (var bar : assessment.packing()) {
            store.routedStockState(bar.stockId(), "AVAILABLE", "RESERVED");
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
        return new MaterialWork(context.batch(),minimum,kerf,bars,replacements.outstanding(context.batch()));
    }

    Measurement recordMeasurement(String user, Context context, long stockId, Measurement input, boolean executing) {
        if (!context.skill().equals("CUTTING")) throw new IllegalArgumentException("Only a cutting job can measure stock output.");
        if (input == null || input.outputs()==null || input.reusableMm()<0 || input.scrapMm()<0 || input.lossMm()<0)
            throw new IllegalArgumentException("Enter nonnegative measured material lengths and all output pieces.");
        var expected = cuts(context.batch(),stockId,false);
        if (input.outputs().size() > 2000 || input.outputs().stream().anyMatch(cut -> cut==null || cut.component()==null || cut.quantity()<1))
            throw new IllegalArgumentException("Identify each accepted output by order, component and positive quantity.");
        var outputs = input.outputs().stream().sorted(CUT_ORDER).toList();
        var rejected = normalizeRejected(input.rejected());
        var normalized = new Measurement(input.reusableMm(),input.scrapMm(),input.lossMm(),outputs,rejected);
        var recorded = measurement(context.batch(),stockId);
        if (recorded != null) {
            state(recorded.equals(normalized),"This stock unit already has a different measured output.");
            return recorded;
        }
        state(executing, "Start this cutting job before measuring output.");
        validateDisposition(expected,outputs,rejected);
        int length = one(store.jdbc.queryForList("""
            SELECT s.length_mm FROM routed_batch_bars b JOIN stock_units s ON s.id=b.stock_id
            WHERE b.batch_id=? AND b.stock_id=? AND s.status='RESERVED'
            """,Integer.class,context.batch(),stockId),"Reserved production stock");
        long finished = outputs.stream().mapToLong(cut -> cut.length() * (long)cut.quantity()).sum();
        long rejectedLength = rejected.stream().mapToLong(cut -> cut.length() * (long)cut.quantity()).sum();
        state(finished + rejectedLength + input.reusableMm() + input.scrapMm() + input.lossMm() == length,
            "Accepted output, rejected output, scrap, remnant and cutting loss must conserve input length.");
        state(input.reusableMm()==0 || input.reusableMm()>=minimum(context.batch()), "Reusable length is below this batch's captured minimum.");
        store.jdbc.update("""
            INSERT INTO routed_bar_measurements (batch_id,stock_id,reusable_mm,scrap_mm,loss_mm,inspector,measured_at)
            VALUES (?,?,?,?,?,?,?)
            """,context.batch(),stockId,input.reusableMm(),Math.toIntExact(input.scrapMm()+rejectedLength),input.lossMm(),user,store.now());
        for (var cut : outputs)
            store.jdbc.update("""
                INSERT INTO routed_measured_cuts (batch_id,stock_id,order_id,component_code,length_mm,quantity)
                VALUES (?,?,?,?,?,?)
                """,context.batch(),stockId,cut.orderId(),cut.component(),cut.length(),cut.quantity());
        int disposition = 0;
        for (var cut : rejected)
            store.jdbc.update("INSERT INTO routed_rejected_cuts VALUES (?,?,?,?,?,?,?,?)",context.batch(),stockId,++disposition,
                cut.orderId(),cut.component(),cut.length(),cut.quantity(),cut.reason());
        store.audit(user,"ROUTED_OUTPUT_MEASURED","Stock "+stockId,"Batch "+context.batch()
            + ". Rejected pieces: "+rejected.stream().mapToInt(RejectedCut::quantity).sum());
        store.lock.incrementVersion();
        return normalized;
    }

    private List<RejectedCut> normalizeRejected(List<RejectedCut> input) {
        if (input == null) return List.of();
        if (input.size() > 2000 || input.stream().anyMatch(row -> row == null || row.component() == null
            || row.length()<1 || row.length()>1_000_000 || row.quantity()<1 || row.quantity()>2000))
            throw new IllegalArgumentException("Record each rejected piece with its measured positive length and quantity.");
        return input.stream().map(row -> new RejectedCut(row.orderId(),row.component(),row.length(),row.quantity(),
                text(row.reason(),250,"a reason for rejected output")))
            .sorted(java.util.Comparator.comparingLong(RejectedCut::orderId).thenComparing(RejectedCut::component)
                .thenComparingInt(RejectedCut::length).thenComparing(RejectedCut::reason).thenComparingInt(RejectedCut::quantity))
            .toList();
    }

    private void validateDisposition(List<Cut> expected, List<Cut> outputs, List<RejectedCut> rejected) {
        var byKey = new HashMap<CutKey, Cut>();
        var balances = new HashMap<CutKey, Integer>();
        for (var piece : expected) {
            var key = new CutKey(piece.orderId(),piece.component());
            byKey.put(key,piece);
            balances.put(key,piece.quantity());
        }
        var accepted = new HashSet<CutKey>();
        for (var cut : outputs) {
            var key = new CutKey(cut.orderId(),cut.component());
            var planned = byKey.get(key);
            state(planned!=null && accepted.add(key) && planned.length()==cut.length() && cut.quantity()<=planned.quantity(),
                "Accepted output must use the planned component and length and remain within the planned quantity.");
            balances.compute(key,(k,quantity) -> quantity-cut.quantity());
        }
        for (var cut : rejected) {
            var key = new CutKey(cut.orderId(),cut.component());
            int remaining = balances.getOrDefault(key,0);
            state(cut.quantity()<=remaining,"Rejected output exceeds the number of unaccounted planned pieces.");
            balances.put(key,remaining-cut.quantity());
        }
        state(!expected.isEmpty() && balances.values().stream().allMatch(quantity -> quantity==0),
            "Account for every planned piece as accepted or rejected.");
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
            """,(r,n) -> {
            var rejected = store.jdbc.query("""
                SELECT order_id,component_code,length_mm,quantity,reason FROM routed_rejected_cuts
                WHERE batch_id=? AND stock_id=? ORDER BY disposition_no
                """,(row,index)->new RejectedCut(row.getLong(1),row.getString(2),row.getInt(3),row.getInt(4),row.getString(5)),batch,stockId);
            int scrap = r.getInt(2)-rejected.stream().mapToInt(cut -> cut.length()*cut.quantity()).sum();
            return new Measurement(r.getInt(1),scrap,r.getInt(3),cuts(batch,stockId,true),rejected);
        },batch,stockId)
            .stream().findFirst().orElse(null);
    }

    private int minimum(long batch) {
        return store.jdbc.queryForObject("""
            SELECT COALESCE(p.remnant_min_mm,1) FROM routed_batches b
            LEFT JOIN factory_profile_revisions p ON p.revision=b.profile_revision WHERE b.id=?
            """, Integer.class, batch);
    }

    void completed(String username, Context context, String workOrder) {
        if (context.skill().equals("CUTTING") && remaining(context.batch(), null, true) == 0) {
            consume(username, context.batch());
            var orders = store.jdbc.queryForList("SELECT order_id FROM routed_batch_orders WHERE batch_id=?", Long.class, context.batch());
            for (Long order : orders) markProduced(username,context.batch(),order);
        } else if (!context.skill().equals("CUTTING")) markProduced(username,context.batch(),context.order());
        store.jdbc.update("UPDATE work_orders SET material_ready=0 WHERE code=?", workOrder);
    }

    private void markProduced(String user, long batch, long order) {
        if (remaining(batch,order,false) == 0 && store.jdbc.update(
            "UPDATE factory_orders SET status='PRODUCED' WHERE id=? AND status='PLANNED'",order)==1)
            store.audit(user,"ROUTED_ORDER_PRODUCED","Order "+order,null);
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
        state(replacements.outstanding(batch).isEmpty(), "Reserve and measure the outstanding replacement cuts before completing the batch.");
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
            var physical = new ArrayList<>(measured.outputs());
            measured.rejected().forEach(cut -> physical.add(new Cut(cut.orderId(),cut.component(),cut.length(),cut.quantity())));
            long rejectedLength = measured.rejected().stream().mapToLong(cut -> (long) cut.length()*cut.quantity()).sum();
            int totalScrap = Math.toIntExact(measured.scrapMm()+rejectedLength);
            long finished = physical.stream().mapToLong(cut -> (long) cut.length() * cut.quantity()).sum();
            state(finished + tail + measured.scrapMm() + measured.lossMm() == source.length(),
                "Routed cutting measurements do not conserve input length.");
            boolean reusable = tail > 0;
            BigDecimal tailValue = share(source.cost(), tail, source.length());
            store.routedStockState(stockId, "RESERVED", "CONSUMED");
            store.movement(stockId, null, "CONSUME", username);
            if (reusable) {
                long child = nextStockId++;
                store.jdbc.update("""
                    INSERT INTO stock_units (id,material,origin_ref,parent_id,length_mm,cost,status,grade,profile,location)
                    VALUES (?,?,?,?,?,?,'AVAILABLE',?,?,?)
                    """, child, source.material(), source.lot(), stockId, tail, tailValue, source.grade(), source.profile(), source.location());
                store.movement(child, null, "REMNANT", username);
            }
            if (totalScrap > 0) {
                store.jdbc.update("UPDATE routed_batch_bars SET scrap_mm=?,scrap_value=? WHERE batch_id=? AND stock_id=?",
                    totalScrap, share(source.cost(),totalScrap,source.length()), batch, stockId);
            }
            allocateMaterial(source.cost(), source.length(), tail, physical, costByOrder);
        }
        costByOrder.forEach((order, cost) -> store.jdbc.update(
            "UPDATE routed_batch_orders SET actual_material_cost=? WHERE batch_id=? AND order_id=?", cost, batch, order));
        store.jdbc.update("UPDATE routed_batches SET material_status='CONSUMED' WHERE id=?", batch);
        store.audit(username, "ROUTED_MATERIAL_CONSUMED", "Selection " + batch, "Reconciled measured outputs, scrap, losses and reusable remnants.");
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
