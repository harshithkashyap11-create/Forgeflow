package com.forgeflow.factory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class OrdersService {
    private final FactoryStore store;

    private final ProductEnquiries productEnquiries;

    OrdersService(FactoryStore store, ProductEnquiries productEnquiries) {
        this.store = store;
        this.productEnquiries = productEnquiries;
    }

    @Transactional
    public Map<String, Long> enquire(String username, Enquiry input) {
        String customer = text(input.customer(), 100, "a customer name");
        String material = material(input.material());
        if (input.lengthMm() < 1 || input.lengthMm() > 1_000_000 || input.quantity() < 1 || input.quantity() > 2000) {
            throw new IllegalArgumentException("Enter a piece length of 1–1,000,000 mm and quantity of 1–2,000.");
        }
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales"));
        store.profile.requireOpenForNewWork();
        long id = store.nextOrder();
        store.jdbc.update("INSERT INTO factory_orders (id, customer, material, length_mm, quantity, status) VALUES (?,?,?,?,?,'ENQUIRY')",
            id, customer, material, input.lengthMm(), input.quantity());
        store.audit(username, "ENQUIRY_CREATED", "Order " + id, null);
        store.lock.incrementVersion();
        return Map.of("id", id);
    }

    @Transactional
    public void quote(String username, long id, Quote input) {
        var price = money(input.sellingPrice());
        var estimate = money(input.estimatedCost());
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales"));
        state(!productEnquiries.isProductOrder(id), "Use the product quotation workflow for this enquiry.");
        var order = store.order(id);
        state("ENQUIRY".equals(order.status()) || "QUOTED".equals(order.status()), "Only enquiries or open quotes can be quoted.");
        store.jdbc.update("UPDATE factory_orders SET status='QUOTED', selling_price=?, quoted_cost=? WHERE id=?", price, estimate, id);
        store.audit(username, "QUOTE_RECORDED", "Order " + id, "Selling price " + price + ", estimated cost " + estimate);
        store.lock.incrementVersion();
    }

    @Transactional
    public void approve(String username, long id) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.salesApproval());
        store.profile.requireOpenForNewWork();
        state(!productEnquiries.isProductOrder(id), "Use the product quotation workflow for this enquiry.");
        var quote = store.order(id);
        state("QUOTED".equals(quote.status()), "Record a quote before approving the order.");
        if (!actor.manager() && !actor.executive()) {
            BigDecimal limit = store.profile.operatingContext().salesApprovalLimit();
            state(limit.signum() > 0 && quote.sellingPrice().compareTo(limit) <= 0,
                "This quotation requires factory management approval.");
        }
        change(username, id, "APPROVED", null);
    }

    @Transactional
    public void inspect(String username, long id, Inspection input) {
        String notes = text(input.notes(), 250, "inspection notes");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.quality());
        var order = store.order(id);
        state("PRODUCED".equals(order.status()), "Only completed production can be inspected.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM quality_inspections WHERE order_id=?", Integer.class, id)==0,
            "Use quantity inspection to continue reviewing this order.");
        if (input.acceptedQuantity() < 0 || input.acceptedQuantity() > order.quantity()) {
            throw new IllegalArgumentException("Accepted quantity must be within the order quantity.");
        }
        store.jdbc.update("""
            INSERT INTO quality_inspections (order_id,accepted_quantity,notes,inspector,recorded_at) VALUES (?,?,?,?,?)
            """, id, input.acceptedQuantity(), notes, username, store.now());
        change(username, id, input.acceptedQuantity() == order.quantity() ? "PASSED" : "REJECTED",
            input.acceptedQuantity() + " of " + order.quantity() + " pieces accepted");
    }

    @Transactional
    public void dispatch(String username, long id, Dispatch input) {
        String reference = text(input.reference(), 100, "a dispatch reference");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Dispatch"));
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM shipments WHERE order_id=? AND status<>'CANCELLED'", Integer.class, id)==0,
            "Continue dispatch from the existing shipment records.");
        state("PASSED".equals(store.order(id).status()), "Dispatch requires an accepted inspection for the full order.");
        store.jdbc.update("UPDATE factory_orders SET dispatch_ref=? WHERE id=?", reference, id);
        change(username, id, "DISPATCHED", reference);
    }

    @Transactional(readOnly = true)
    public Cost cost(String username, long id) {
        var actor = store.access.actor(username);
        actor.require(actor.financeView());
        var order = store.order(id);
        String currency = store.profile.operatingContext().currency();
        BigDecimal payments = total(id, "PAYMENT");
        BigDecimal expenses = total(id, "EXPENSE");
        if (productEnquiries.isProductOrder(id)) return routedCost(order,currency,payments,expenses);
        long finished = (long) order.lengthMm() * order.quantity();
        var results = store.jdbc.query("""
            SELECT po.actual_material_cost, p.kerf_mm, p.status,
                (SELECT SUM(1.0 * b.remnant_mm * c.quantity /
                    (SELECT SUM(1.0 * c2.quantity) FROM plan_cuts c2 WHERE c2.plan_id=c.plan_id AND c2.stock_id=c.stock_id))
                 FROM plan_cuts c JOIN plan_bars b ON b.plan_id=c.plan_id AND b.stock_id=c.stock_id
                 WHERE c.plan_id=p.id AND c.order_id=po.order_id) AS remnant_share,
                (SELECT SUM(r.active_seconds) FROM assignments a JOIN production_runs r ON r.assignment_id=a.id
                 WHERE a.work_order=p.work_order AND a.status='COMPLETED') AS seconds,
                (SELECT SUM(1.0 * o.length_mm * o.quantity) FROM plan_orders all_orders
                 JOIN factory_orders o ON o.id=all_orders.order_id WHERE all_orders.plan_id=p.id) AS batch_length,
                (SELECT SUM(r.active_seconds * COALESCE(c.labour_rate,600))
                 FROM assignments a JOIN production_runs r ON r.assignment_id=a.id
                 LEFT JOIN factory_profile_revisions c ON c.revision=r.rate_revision
                 WHERE a.work_order=p.work_order AND a.status='COMPLETED') AS labour_seconds,
                (SELECT SUM(r.active_seconds * COALESCE(c.machine_rate,0))
                 FROM assignments a JOIN production_runs r ON r.assignment_id=a.id
                 LEFT JOIN factory_profile_revisions c ON c.revision=r.rate_revision
                 WHERE a.work_order=p.work_order AND a.status='COMPLETED') AS machine_seconds
            FROM plan_orders po JOIN factory_plans p ON p.id=po.plan_id
            WHERE po.order_id=? AND p.status IN ('APPROVED','PUBLISHED','CONSUMED')
            """, (r, i) -> {
                BigDecimal material = r.getBigDecimal(1);
                long kerf = (long) order.quantity() * r.getInt(2);
                BigDecimal share = r.getBigDecimal(4);
                long inputShare = finished + kerf + share.setScale(0, RoundingMode.HALF_UP).longValueExact();
                var seconds = r.getBigDecimal(5);
                Long active = seconds == null ? null : seconds.multiply(BigDecimal.valueOf(finished))
                    .divide(r.getBigDecimal(6), 0, RoundingMode.HALF_UP).longValueExact();
                BigDecimal labour = allocatedCost(r.getBigDecimal(7), finished, r.getBigDecimal(6));
                BigDecimal machine = allocatedCost(r.getBigDecimal(8), finished, r.getBigDecimal(6));
                BigDecimal conversion = labour == null ? null : labour.add(machine);
                BigDecimal direct = conversion == null || material == null ? null : material.add(conversion).add(expenses);
                BigDecimal contribution = direct == null || !List.of("DISPATCHED","CLOSED").contains(order.status()) ? null
                    : order.sellingPrice().subtract(direct);
                return new Cost(currency, order.sellingPrice(), order.quotedCost(), material, conversion, direct, labour, machine,
                    contribution, active, finished, inputShare, material == null ? null : finished + kerf,
                    material == null ? null : kerf, payments, expenses);
            }, id);
        return results.isEmpty() ? new Cost(currency, order.sellingPrice(), order.quotedCost(), null, null,
            null, null, null, null, null, finished, null, null, null, payments, expenses) : results.getFirst();
    }


    private Cost routedCost(Order order,String currency,BigDecimal payments,BigDecimal expenses) {
        long finished = store.jdbc.queryForObject("""
            SELECT SUM(c.length_mm*c.quantity*o.quantity) FROM product_components c
            JOIN product_order_specs s ON s.revision_id=c.revision_id JOIN factory_orders o ON o.id=s.order_id
            WHERE s.order_id=?
            """,Long.class,order.id());
        BigDecimal material = store.jdbc.query("""
            SELECT actual_material_cost FROM routed_batch_orders WHERE order_id=?
            """, (r,n) -> r.getBigDecimal(1),order.id()).stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        boolean missingExpense = store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM product_quotations q WHERE q.order_id=? AND q.other_cost>0
            AND q.quote_version=(SELECT MAX(v.quote_version) FROM product_quotations v WHERE v.order_id=q.order_id)
            AND NOT EXISTS (SELECT 1 FROM order_financial_records f WHERE f.order_id=q.order_id AND f.kind='EXPENSE')
            """, Integer.class, order.id()) > 0;
        return store.jdbc.queryForObject("""
            SELECT SUM(r.active_seconds), SUM(r.active_seconds*COALESCE(c.labour_rate,600)),
                SUM(r.active_seconds*COALESCE(c.machine_rate,0)) FROM routed_jobs j
            JOIN assignments a ON a.work_order=j.work_order AND a.status='COMPLETED'
            JOIN production_runs r ON r.assignment_id=a.id
            LEFT JOIN factory_profile_revisions c ON c.revision=r.rate_revision WHERE j.order_id=?
            """, (r,n) -> {
            Long active = r.getObject(1,Long.class);
            BigDecimal labour = allocatedCost(r.getBigDecimal(2),1,BigDecimal.ONE);
            BigDecimal machine = allocatedCost(r.getBigDecimal(3),1,BigDecimal.ONE);
            BigDecimal conversion = labour==null ? null : labour.add(machine);
            BigDecimal direct = conversion==null || material==null || missingExpense || !productionComplete(order)
                ? null : material.add(conversion).add(expenses);
            BigDecimal contribution = direct==null || !List.of("DISPATCHED","CLOSED").contains(order.status()) ? null : order.sellingPrice().subtract(direct);
            return new Cost(currency,order.sellingPrice(),order.quotedCost(),material,conversion,direct,labour,machine,
                contribution,active,finished,null,null,null,payments,expenses);
        },order.id());
    }

    static boolean productionComplete(Order order) {
        return List.of("PRODUCED", "PASSED", "REJECTED", "DISPATCHED", "CLOSED").contains(order.status());
    }

    private BigDecimal allocatedCost(BigDecimal rateSeconds, long finishedLength, BigDecimal batchLength) {
        return rateSeconds == null ? null : rateSeconds.multiply(BigDecimal.valueOf(finishedLength))
            .divide(batchLength.multiply(BigDecimal.valueOf(3600)), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal total(long order, String kind) {
        return store.jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM order_financial_records WHERE order_id=? AND kind=?", BigDecimal.class, order, kind);
    }

    @Transactional
    public Map<String, Long> financialRecord(String username, long order, FinancialInput input) {
        if (input == null || !("PAYMENT".equals(input.kind()) || "EXPENSE".equals(input.kind())) || input.date() == null || input.date().getYear() < 1 || input.date().getYear() > 9999)
            throw new IllegalArgumentException("Provide a payment or expense and date.");
        BigDecimal amount = money(input.amount());
        if (amount.signum() <= 0) throw new IllegalArgumentException("Amount must be positive.");
        String reference = text(input.reference(), 100, "a unique reference");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.financeRecord());
        var existingOrder = store.requireOpenOrder(order);
        state(existingOrder.sellingPrice() != null, "Record a quotation first.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM order_financial_records WHERE reference=?", Integer.class, reference) == 0,
            "That reference has already been recorded for a financial transaction.");
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        store.jdbc.update(c -> {
            var p = c.prepareStatement("INSERT INTO order_financial_records (order_id,kind,amount,record_date,reference,actor,recorded_at) VALUES (?,?,?,?,?,?,?)", new String[]{"id"});
            p.setLong(1, order); p.setString(2, input.kind()); p.setBigDecimal(3, amount);
            p.setDate(4, java.sql.Date.valueOf(input.date())); p.setString(5, reference); p.setString(6, username); p.setTimestamp(7, store.now());
            return p;
        }, keys);
        long id = java.util.Objects.requireNonNull(keys.getKey()).longValue();
        store.audit(username, "FINANCIAL_RECORDED", "Order " + order, input.kind() + " " + reference + " " + amount);
        store.lock.incrementVersion();
        return Map.of("id", id);
    }

    @Transactional
    public Map<String, Long> reverseFinancial(String username, long order, long record, Reason input) {
        String reason = text(input.reason(), 250, "a reversal reason");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.financeReverse());
        store.requireOpenOrder(order);
        var entries = store.jdbc.queryForList("SELECT kind,amount FROM order_financial_records WHERE id=? AND order_id=? AND reversed_id IS NULL", record, order);
        state(!entries.isEmpty(), "Original financial record was not found.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM order_financial_records WHERE reversed_id=?", Integer.class, record) == 0,
            "This record has already been reversed.");
        var entry = entries.getFirst();
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        store.jdbc.update(c -> {
            var p = c.prepareStatement("INSERT INTO order_financial_records (order_id,kind,amount,record_date,reversed_id,reason,actor,recorded_at) VALUES (?,?,?,?,?,?,?,?)", new String[]{"id"});
            p.setLong(1,order); p.setString(2,(String)entry.get("KIND")); p.setBigDecimal(3,((BigDecimal)entry.get("AMOUNT")).negate());
            p.setDate(4, java.sql.Date.valueOf(store.now().toLocalDateTime().toLocalDate())); p.setLong(5,record); p.setString(6,reason); p.setString(7,username); p.setTimestamp(8,store.now());
            return p;
        }, keys);
        store.audit(username,"FINANCIAL_REVERSED","Order " + order,"Record " + record + ": " + reason);
        store.lock.incrementVersion();
        return Map.of("id", java.util.Objects.requireNonNull(keys.getKey()).longValue());
    }

    public java.util.List<Map<String,Object>> financialHistory(String username, long order) {
        var actor = store.access.actor(username);
        actor.require(actor.financeView());
        store.order(order);
        return store.jdbc.queryForList("SELECT id,kind,amount,record_date,reference,reversed_id,reason,actor,recorded_at FROM order_financial_records WHERE order_id=? ORDER BY id", order);
    }

    private void change(String username, long id, String status, String detail) {
        store.jdbc.update("UPDATE factory_orders SET status=? WHERE id=?", status, id);
        store.audit(username, "ORDER_" + status, "Order " + id, detail);
        store.lock.incrementVersion();
    }
}
