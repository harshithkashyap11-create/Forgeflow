package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import static com.forgeflow.factory.FactoryStore.*;

@Service
class RoutedReplacements {
    record Need(long orderId, String component, String material, String grade, String profile, int length, int quantity) {}
    record Review(long batchId, long version, String status, List<Need> needs, List<RoutedProduction.PackedBar> bars, String detail) {}
    record Approval(long version, String reason) {}
    record Plan(long id, long batchId, long reviewedVersion, String actor, String reason, List<Long> stockIds) {}

    private final FactoryStore store;
    private final TransactionTemplate tx;

    RoutedReplacements(FactoryStore store, org.springframework.transaction.PlatformTransactionManager manager) {
        this.store = store;
        this.tx = new TransactionTemplate(manager);
    }

    List<Need> outstanding(long batch) {
        return store.jdbc.query("""
            WITH rejected AS (
                SELECT order_id,component_code,SUM(quantity) AS pieces FROM routed_rejected_cuts
                WHERE batch_id=? GROUP BY order_id,component_code
            ), replacements AS (
                SELECT c.order_id,c.component_code,SUM(c.quantity) AS pieces FROM routed_batch_cuts c
                JOIN routed_batch_bars b ON b.batch_id=c.batch_id AND b.stock_id=c.stock_id
                WHERE c.batch_id=? AND b.replacement_plan_id IS NOT NULL GROUP BY c.order_id,c.component_code
            )
            SELECT r.order_id,r.component_code,p.material_code,p.grade,p.profile,p.length_mm,r.pieces-COALESCE(x.pieces,0)
            FROM rejected r LEFT JOIN replacements x ON x.order_id=r.order_id AND x.component_code=r.component_code
            JOIN product_order_specs o ON o.order_id=r.order_id
            JOIN product_components p ON p.revision_id=o.revision_id AND p.component_code=r.component_code
            WHERE r.pieces>COALESCE(x.pieces,0) ORDER BY r.order_id,r.component_code
            """, (r,n) -> new Need(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getInt(6),r.getInt(7)), batch,batch);
    }

    Review preview(String user, long batch) {
        authorize(user);
        long version = store.lock.version();
        var review = evaluate(batch, version);
        state(store.lock.version()==version, "Factory planning changed during the review. Generate another preview.");
        return review;
    }

    private Review evaluate(long batch, long version) {
        String status = one(store.jdbc.queryForList("SELECT CASE WHEN released_epoch IS NOT NULL THEN 'RELEASED' ELSE material_status END FROM routed_batches WHERE id=?", String.class,batch), "Routed batch");
        var needs = outstanding(batch);
        if (!status.equals("RESERVED")) return new Review(batch,version,"CLOSED",needs,List.of(),status.equals("RELEASED") ? "This batch's reservations were released." : "This batch's material is already reconciled.");
        if (store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_batch_bars b WHERE b.batch_id=? AND NOT EXISTS (
                SELECT 1 FROM routed_bar_measurements m WHERE m.batch_id=b.batch_id AND m.stock_id=b.stock_id)
            """, Integer.class,batch) > 0)
            return new Review(batch,version,"MEASURE_FIRST",needs,List.of(),"Measure the remaining reserved bars before reviewing replacements.");
        if (needs.isEmpty()) return new Review(batch,version,"NO_DEMAND",needs,List.of(),"There is no outstanding replacement demand.");
        int kerf = store.jdbc.queryForObject("SELECT kerf_mm FROM routed_batches WHERE id=?", Integer.class,batch);
        record Specification(String material, String grade, String profile) {}
        Map<Specification, List<StockCutting.Demand>> groups = new LinkedHashMap<>();
        for (int index=0; index<needs.size(); index++) {
            var need = needs.get(index);
            var spec = new Specification(need.material(),need.grade(),need.profile());
            groups.computeIfAbsent(spec, ignored -> new ArrayList<>()).add(new StockCutting.Demand(index+1,need.length(),need.quantity()));
        }
        var packed = new ArrayList<RoutedProduction.PackedBar>();
        for (var entry : groups.entrySet()) {
            var spec = entry.getKey();
            try {
                var units = store.available(spec.material(),spec.grade(),spec.profile());
                var result = new StockCutting().plan(units, entry.getValue(), kerf, StockCutting.Strategy.BEST_FIT);
                for (var bar : result.bars()) {
                    var cuts = bar.cuts().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(cut -> {
                        var need = needs.get(Math.toIntExact(cut.getKey())-1);
                        return new RoutedProduction.Cut(need.orderId(),need.component(),need.length(),cut.getValue());
                    }).toList();
                    packed.add(new RoutedProduction.PackedBar(bar.stockId(),bar.remaining(),cuts));
                }
            } catch (StockCutting.SearchFailure failure) {
                return new Review(batch,version,failure.status().name(),needs,List.of(),failure.getMessage());
            } catch (IllegalArgumentException limited) {
                return new Review(batch,version,"SEARCH_LIMIT",needs,List.of(),limited.getMessage());
            }
        }
        return new Review(batch,version,"READY",needs,List.copyOf(packed),"Compatible stock fits the outstanding replacements with the batch's captured kerf.");
    }

    Plan approve(String user, long batch, Approval input) {
        authorize(user);
        String reason = text(input.reason(),250,"a replacement reason");
        var existing = find(batch, input.version());
        var review = existing == null ? evaluate(batch, store.lock.version()) : null;
        return tx.execute(transaction -> {
            store.lock.lockFactory();
            authorize(user);
            var recorded = find(batch, input.version());
            if (recorded != null) {
                state(recorded.reason().equals(reason), "This review was already approved with a different reason.");
                return recorded;
            }
            state(review != null && store.lock.version()==input.version() && review.version()==input.version(),
                "The replacement review is stale. Generate another preview.");
            state(review.status().equals("READY"),review.detail());
            long plan = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM routed_replacement_plans",Long.class);
            store.jdbc.update("""
                INSERT INTO routed_replacement_plans (id,batch_id,reviewed_version,actor,reason,recorded_at) VALUES (?,?,?,?,?,?)
                """, plan,batch,input.version(),user,reason,store.now());
            for (var bar : review.bars()) {
                store.routedStockState(bar.stockId(),"AVAILABLE","RESERVED");
                store.movement(bar.stockId(),null,"RESERVE",user);
                store.jdbc.update("""
                    INSERT INTO routed_batch_bars (batch_id,stock_id,planned_tail_mm,replacement_plan_id) VALUES (?,?,?,?)
                    """, batch,bar.stockId(),bar.tailMm(),plan);
                for (var cut : bar.cuts())
                    store.jdbc.update("INSERT INTO routed_batch_cuts VALUES (?,?,?,?,?,?)",
                        batch,bar.stockId(),cut.orderId(),cut.component(),cut.length(),cut.quantity());
            }
            store.audit(user,"ROUTED_REPLACEMENT_RESERVED","Selection "+batch,"Replacement "+plan+". "+reason);
            store.lock.incrementVersion();
            return find(batch,input.version());
        });
    }

    private Plan find(long batch, long version) {
        return store.jdbc.query("""
            SELECT id,actor,reason FROM routed_replacement_plans WHERE batch_id=? AND reviewed_version=?
            """, (r,n) -> {
            long id = r.getLong(1);
            var stock = store.jdbc.queryForList("SELECT stock_id FROM routed_batch_bars WHERE replacement_plan_id=? ORDER BY stock_id",Long.class,id);
            return new Plan(id,batch,version,r.getString(2),r.getString(3),stock);
        }, batch,version).stream().findFirst().orElse(null);
    }

    private void authorize(String user) {
        var actor = store.access.actor(user);
        actor.require(actor.manager());
    }
}
