package com.forgeflow.factory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class OrderLifecycle {
    record Change(String action, long version, String reason) {}
    record Commitment(String kind, long id, List<Long> orderIds, List<Long> stockIds) {}
    record AssignmentImpact(long id, String code, String status, boolean started) {}
    record Dependency(String operation, String predecessor) {}
    record Purchase(long id, String status) {}
    record MoneyImpact(int activeUnitsInvoiced, BigDecimal outstanding, int ledgerEntries, boolean unallocatedPayment) {}
    record Impact(long orderId, long version, String status, Instant changedAt, List<Commitment> commitments,
                  List<AssignmentImpact> assignments, List<Dependency> dependencies, List<Purchase> openPurchases,
                  List<Fulfilment.Shipment> shipments, List<Billing.Invoice> invoices, MoneyImpact money,
                  boolean cancelAllowed, List<String> cancelBlockers, boolean closeAllowed, List<String> closeBlockers) {}

    private final FactoryStore store;
    private final InventoryPlanningService inventory;
    private final Fulfilment fulfilment;
    private final Billing billing;
    private final OrdersService orders;

    OrderLifecycle(FactoryStore store, InventoryPlanningService inventory, Fulfilment fulfilment, Billing billing, OrdersService orders) {
        this.store = store;
        this.inventory = inventory;
        this.fulfilment = fulfilment;
        this.billing = billing;
        this.orders = orders;
    }

    Impact preview(String user, long id) {
        authorize(user);
        long version = store.lock.version();
        var result = impact(user,id,version);
        state(version==store.lock.version(),"Factory planning changed while reading the order. Refresh the impact preview.");
        return result;
    }

    @Transactional
    public Impact apply(String user, long id, Change input) {
        String reason = text(input.reason(),250,"an order change reason");
        store.lock.lockFactory();
        authorize(user);
        state(store.lock.version()==input.version(),"This order review is stale. Refresh the impact preview.");
        var reviewed = impact(user,id,input.version());
        String next;
        if ("CANCEL".equals(input.action())) {
            state(reviewed.cancelAllowed(),String.join(" ",reviewed.cancelBlockers()));
            for (var commitment : reviewed.commitments()) {
                if (commitment.kind().equals("ROUTED")) releaseRouted(user,commitment);
                else inventory.cancel(user,commitment.id(),new Reason(reason));
            }
            next = "CANCELLED";
        } else if ("CLOSE".equals(input.action())) {
            state(reviewed.closeAllowed(),String.join(" ",reviewed.closeBlockers()));
            next = "CLOSED";
        } else {
            throw new IllegalArgumentException("Choose cancellation or closure.");
        }
        state(store.jdbc.update("""
            UPDATE factory_orders SET lifecycle_status=?,lifecycle_epoch=? WHERE id=? AND lifecycle_status IS NULL
            """,next,store.nowInstant().getEpochSecond(),id)==1,"This order has already been cancelled or closed.");
        store.audit(user,"ORDER_"+next,"Order "+id,reason+" (review version "+input.version()+")");
        store.lock.incrementVersion();
        return impact(user,id,store.lock.version());
    }

    private Impact impact(String user,long id,long version) {
        var order = store.order(id);
        var commitments = commitments(id);
        var assignments = assignments(id);
        var dependencies = store.jdbc.query("""
            SELECT d.work_order,d.predecessor FROM routed_job_dependencies d
            JOIN routed_jobs j ON j.work_order=d.work_order
            JOIN routed_jobs p ON p.work_order=d.predecessor
            WHERE j.order_id=? OR p.order_id=? ORDER BY d.work_order,d.predecessor
            """,(r,n)->new Dependency(r.getString(1),r.getString(2)),id,id);
        var purchases = store.jdbc.query("""
            SELECT id,status FROM purchase_orders WHERE source_order=? AND status IN ('REQUESTED','APPROVED','ORDERED','PARTIAL') ORDER BY id
            """,(r,n)->new Purchase(r.getLong(1),r.getString(2)),id);
        var delivery = fulfilment.summary(id);
        var account = billing.view(user,id);
        int ledger = store.jdbc.queryForObject("SELECT COUNT(*) FROM order_financial_records WHERE order_id=?",Integer.class,id);
        var cancel = new ArrayList<String>();
        if (!List.of("ENQUIRY","QUOTED","APPROVED","PLANNED").contains(order.status()) || order.dispatchRef()!=null)
            cancel.add("Only an open order with unstarted production can be cancelled.");
        if (commitments.stream().anyMatch(value -> value.orderIds().size()!=1))
            cancel.add("This order shares stock or work with other orders. Review the shared batch separately.");
        if (store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_job_dependencies d JOIN routed_jobs j ON j.work_order=d.work_order
            JOIN routed_jobs p ON p.work_order=d.predecessor
            WHERE (j.order_id=? OR p.order_id=?) AND j.batch_id<>p.batch_id
            """,Integer.class,id,id)>0) cancel.add("Another batch depends on this order's work.");
        if (assignments.stream().anyMatch(AssignmentImpact::started) || hasMeasurements(id))
            cancel.add("Production or measurement has already started.");
        if (!purchases.isEmpty()) cancel.add("Resolve open purchases before cancellation.");
        if (!delivery.shipments().isEmpty() || !account.invoices().isEmpty() || ledger>0)
            cancel.add("The order has shipment or financial history that requires review.");
        var close = new ArrayList<String>();
        if (!OrdersService.productionComplete(order) || "CLOSED".equals(order.status()))
            close.add("Only a completed and open order can be closed.");
        if (account.delivered()!=order.quantity()) close.add("Deliver all ordered units and reconcile any remaining quality exceptions.");
        if (account.invoiced()!=order.quantity() || account.receivables().signum()!=0 || !account.unallocatedPayments().isEmpty())
            close.add("Invoice all delivered units and settle the outstanding balance and allocations.");
        if (!purchases.isEmpty()) close.add("Resolve open purchases before closure.");
        if (close.isEmpty() && orders.cost(user,id).actualDirectCost()==null)
            close.add("Record the outstanding direct costs before closure.");
        Long changed = store.jdbc.queryForObject("SELECT lifecycle_epoch FROM factory_orders WHERE id=?",Long.class,id);
        return new Impact(id,version,order.status(),changed==null?null:Instant.ofEpochSecond(changed),commitments,assignments,dependencies,
            purchases,delivery.shipments(),account.invoices(),new MoneyImpact(account.invoiced(),account.receivables(),ledger,
            !account.unallocatedPayments().isEmpty()),cancel.isEmpty(),List.copyOf(cancel),close.isEmpty(),List.copyOf(close));
    }

    private List<Commitment> commitments(long order) {
        return store.jdbc.query("""
            SELECT 'ROUTED',b.id FROM routed_batches b JOIN routed_batch_orders o ON o.batch_id=b.id
            WHERE o.order_id=? AND b.material_status='RESERVED' AND b.released_epoch IS NULL
            UNION ALL
            SELECT 'CUTTING',p.id FROM factory_plans p JOIN plan_orders o ON o.plan_id=p.id
            WHERE o.order_id=? AND p.status IN ('APPROVED','PUBLISHED')
            """,(r,n)->{
            String kind=r.getString(1);
            long id=r.getLong(2);
            if (kind.equals("ROUTED")) return new Commitment(kind,id,
                store.jdbc.queryForList("SELECT order_id FROM routed_batch_orders WHERE batch_id=? ORDER BY order_id",Long.class,id),
                store.jdbc.queryForList("SELECT stock_id FROM routed_batch_bars WHERE batch_id=? ORDER BY stock_id",Long.class,id));
            return new Commitment(kind,id,
                store.jdbc.queryForList("SELECT order_id FROM plan_orders WHERE plan_id=? ORDER BY order_id",Long.class,id),
                store.jdbc.queryForList("SELECT stock_id FROM plan_bars WHERE plan_id=? ORDER BY stock_id",Long.class,id));
        },order,order);
    }

    private List<AssignmentImpact> assignments(long order) {
        return store.jdbc.query("""
            SELECT a.id,a.work_order,a.status,CASE WHEN a.status IN ('IN_PROGRESS','PAUSED','COMPLETED')
              OR EXISTS (SELECT 1 FROM production_runs r WHERE r.assignment_id=a.id) THEN 1 ELSE 0 END
            FROM assignments a WHERE EXISTS (SELECT 1 FROM routed_jobs j WHERE j.work_order=a.work_order AND j.order_id=?)
                OR EXISTS (SELECT 1 FROM factory_plans p JOIN plan_orders o ON o.plan_id=p.id
                   WHERE p.work_order=a.work_order AND o.order_id=?)
            ORDER BY a.id
            """,(r,n)->new AssignmentImpact(r.getLong(1),r.getString(2),r.getString(3),r.getInt(4)==1),order,order);
    }

    private boolean hasMeasurements(long order) {
        return store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM routed_bar_measurements m JOIN routed_batch_orders o ON o.batch_id=m.batch_id WHERE o.order_id=?
            """,Integer.class,order)>0;
    }

    private void releaseRouted(String user,Commitment commitment) {
        long batch=commitment.id();
        state(store.jdbc.update("""
            UPDATE routed_batches SET released_epoch=? WHERE id=? AND material_status='RESERVED' AND released_epoch IS NULL
            """,store.nowInstant().getEpochSecond(),batch)==1,"This batch's material can no longer be released.");
        for (long stock : commitment.stockIds()) {
            store.routedStockState(stock,"RESERVED","AVAILABLE");
            store.movement(stock,null,"RELEASE",user);
        }
        var assigned = store.jdbc.query("""
            SELECT a.id,a.work_order,a.status FROM assignments a JOIN routed_jobs j ON j.work_order=a.work_order
            WHERE j.batch_id=? AND a.status='ASSIGNED' ORDER BY a.id
            """,(r,n)->new AssignmentImpact(r.getLong(1),r.getString(2),r.getString(3),false),batch);
        for (var assignment : assigned) {
            state(store.jdbc.update("""
                UPDATE assignments SET status='CANCELLED' WHERE id=? AND status='ASSIGNED'
                AND EXISTS (SELECT 1 FROM routed_jobs j WHERE j.work_order=assignments.work_order AND j.batch_id=?)
                """,assignment.id(),batch)==1,"The published assignment changed before cancellation.");
            store.jdbc.update("""
                INSERT INTO assignment_audit (assignment_id,work_order,actor,action,recorded_at,event_epoch)
                VALUES (?,?,?,'ORDER_CANCELLED',?,?)
                """,assignment.id(),assignment.code(),user,store.now(),store.nowInstant().getEpochSecond());
        }
        store.jdbc.update("""
            UPDATE work_orders SET material_ready=0 WHERE EXISTS (
                SELECT 1 FROM routed_jobs j WHERE j.work_order=work_orders.code AND j.batch_id=?)
            """,batch);
    }

    private void authorize(String user) {
        var actor=store.access.actor(user);
        actor.require(actor.manager());
    }
}
