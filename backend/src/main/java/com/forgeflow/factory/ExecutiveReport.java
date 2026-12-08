package com.forgeflow.factory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class ExecutiveReport {
    record Expense(String reference, LocalDate date, BigDecimal amount, String description) {}
    record OrderLine(long orderId, int unitsInvoiced, BigDecimal revenue, BigDecimal appliedCost, BigDecimal contribution) {}
    record Report(LocalDate from,LocalDate to,String currency,BigDecimal revenue,BigDecimal cashReceived,BigDecimal receivables,
                  BigDecimal contribution,BigDecimal overhead,BigDecimal operatingProfit,int unresolvedCostOrders,
                  Map<String,Object> material,Map<String,Object> quality,Map<String,Object> delivery,Map<String,Object> machine,
                  List<OrderLine> orders,List<Map<String,Object>> atRisk,List<Map<String,Object>> expenses) {}

    private final FactoryStore store;
    private final OrdersService orders;

    ExecutiveReport(FactoryStore store,OrdersService orders) {
        this.store=store;
        this.orders=orders;
    }

    @Transactional(readOnly=true)
    public Report period(String user,LocalDate from,LocalDate to) {
        var actor=store.access.actor(user);
        actor.require(actor.manager() || actor.executive() || actor.financeReverse() || actor.financeView());
        if (from==null || to==null || from.isAfter(to) || ChronoUnit.DAYS.between(from,to)>366 || to.getYear()>9998)
            throw new IllegalArgumentException("Choose a date range of at most 367 days.");
        LocalDate end=to.plusDays(1);
        var starts=from.atStartOfDay();
        var ends=end.atStartOfDay();
        var invoiceRows=store.jdbc.queryForList("""
            SELECT i.order_id,SUM(l.quantity) AS units,SUM(l.line_amount) AS revenue,
                (SELECT COALESCE(SUM(old_line.quantity),0) FROM invoices old JOIN invoice_lines old_line ON old_line.invoice_id=old.id
                 WHERE old.order_id=i.order_id AND old.status='ISSUED' AND old.issued_date<?) AS prior_units
            FROM invoices i JOIN invoice_lines l ON l.invoice_id=i.id
            WHERE i.status='ISSUED' AND i.issued_date>=? AND i.issued_date<? GROUP BY i.order_id ORDER BY i.order_id
            """,from,from,end);
        var orderLines=invoiceRows.stream().map(row->{
            long id=((Number)row.get("ORDER_ID")).longValue();
            int units=((Number)row.get("UNITS")).intValue();
            var cost=orders.cost(user,id);
            var actual=cost.actualDirectCost();
            int earlier = ((Number)row.get("PRIOR_UNITS")).intValue();
            var denominator = BigDecimal.valueOf(store.order(id).quantity());
            BigDecimal applied=actual==null?null:actual.multiply(BigDecimal.valueOf(earlier + units))
                .divide(denominator,2,RoundingMode.HALF_UP).subtract(actual.multiply(BigDecimal.valueOf(earlier))
                .divide(denominator,2,RoundingMode.HALF_UP));
            var revenue=(BigDecimal)row.get("REVENUE");
            return new OrderLine(id,units,revenue,applied,applied==null?null:revenue.subtract(applied));
        }).toList();
        var revenue=orderLines.stream().map(OrderLine::revenue).reduce(BigDecimal.ZERO,BigDecimal::add);
        int unknown=(int)orderLines.stream().filter(line->line.contribution()==null).count();
        var contribution=unknown==0?orderLines.stream().map(OrderLine::contribution).reduce(BigDecimal.ZERO,BigDecimal::add):null;
        var cash=store.jdbc.queryForObject("""
            SELECT COALESCE(SUM(amount),0) FROM order_financial_records WHERE kind='PAYMENT' AND record_date>=? AND record_date<?
            """,BigDecimal.class,from,end);
        var receivables=store.jdbc.queryForObject("""
            SELECT COALESCE(SUM(l.line_amount-COALESCE((SELECT SUM(a.amount) FROM invoice_payment_allocations a
              WHERE a.invoice_id=i.id AND NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=a.payment_id)),0)),0)
            FROM invoices i JOIN invoice_lines l ON l.invoice_id=i.id WHERE i.status='ISSUED' AND i.issued_date>=? AND i.issued_date<?
            """,BigDecimal.class,from,end);
        var overhead=store.jdbc.queryForObject("""
            SELECT COALESCE(SUM(amount),0) FROM factory_operating_expenses WHERE expense_date>=? AND expense_date<?
            """,BigDecimal.class,from,end);
        var material=store.jdbc.queryForMap("""
            SELECT COALESCE(SUM(s.length_mm),0) AS input_mm,
                COALESCE(SUM(s.length_mm-m.reusable_mm-m.scrap_mm-m.loss_mm),0) AS finished_mm,
                COALESCE(SUM(m.reusable_mm),0) AS reusable_mm,COALESCE(SUM(m.scrap_mm),0) AS scrap_mm,
                COALESCE(SUM(m.loss_mm),0) AS cutting_loss_mm,
                COALESCE(SUM(CASE WHEN s.parent_id IS NOT NULL THEN s.length_mm ELSE 0 END),0) AS reused_mm
            FROM routed_bar_measurements m JOIN stock_units s ON s.id=m.stock_id
            JOIN routed_batches b ON b.id=m.batch_id WHERE b.material_status='CONSUMED' AND m.measured_at>=? AND m.measured_at<?
            """,starts,ends);
        var quality=store.jdbc.queryForMap("""
            SELECT COALESCE(SUM(q.accepted_quantity),0) AS accepted,
                COALESCE(SUM(COALESCE(q.rejected_quantity,o.quantity-q.accepted_quantity)),0) AS rejected,
                COALESCE(SUM(q.rework_quantity),0) AS rework
            FROM quality_inspections q JOIN factory_orders o ON o.id=q.order_id WHERE q.recorded_at>=? AND q.recorded_at<?
            """,starts,ends);
        var delivery=store.jdbc.queryForMap("""
            SELECT COALESCE(SUM(s.quantity),0) AS delivered,
                COALESCE(SUM(CASE WHEN p.order_id IS NOT NULL THEN s.quantity ELSE 0 END),0) AS with_due_date,
                COALESCE(SUM(CASE WHEN s.delivered_date<=p.delivery_date THEN s.quantity ELSE 0 END),0) AS on_time
            FROM shipments s LEFT JOIN product_order_specs p ON p.order_id=s.order_id
            WHERE s.status='DELIVERED' AND s.delivered_date>=? AND s.delivered_date<?
            """,from,end);
        var machine=store.jdbc.queryForMap("""
            SELECT COALESCE(SUM(r.active_seconds),0) AS active_seconds,
                COALESCE(SUM(a.end_epoch-a.start_epoch),0) AS booked_seconds
            FROM assignments a JOIN production_runs r ON r.assignment_id=a.id
            WHERE a.status='COMPLETED' AND EXISTS (SELECT 1 FROM assignment_audit x WHERE x.assignment_id=a.id
                AND x.action='COMPLETED' AND x.recorded_at>=? AND x.recorded_at<?)
            """,starts,ends);
        var atRisk=store.jdbc.queryForList("""
            SELECT p.order_id, o.customer, p.delivery_date, o.status,
                o.quantity-COALESCE((SELECT SUM(s.quantity) FROM shipments s WHERE s.order_id=o.id AND s.status='DELIVERED'),0) AS due_units
            FROM product_order_specs p JOIN factory_orders o ON o.id=p.order_id WHERE p.delivery_date<?
                AND o.quantity>COALESCE((SELECT SUM(s.quantity) FROM shipments s WHERE s.order_id=o.id AND s.status='DELIVERED'),0)
                AND EXISTS (SELECT 1 FROM product_quotations q WHERE q.order_id=o.id AND q.status IN ('ACCEPTED','CONFIRMED'))
            ORDER BY p.delivery_date,p.order_id FETCH FIRST 100 ROWS ONLY
            """,end.plusDays(7));
        var expenses=store.jdbc.queryForList("""
            SELECT id,reference,expense_date,amount,description,reversed_id,recorded_by FROM factory_operating_expenses
            WHERE expense_date>=? AND expense_date<? ORDER BY expense_date,id
            """,from,end);
        return new Report(from,to,store.profile.operatingContext().currency(),revenue,cash,receivables,
            contribution,overhead,contribution==null?null:contribution.subtract(overhead),unknown,material,quality,delivery,machine,
            orderLines,atRisk,expenses);
    }

    @Transactional
    public void expense(String user,Expense input) {
        store.lock.lockFactory();
        var actor=store.access.actor(user);
        actor.require(actor.financeRecord());
        String reference=text(input.reference(),100,"an expense reference");
        String description=text(input.description(),250,"an expense description");
        var amount=money(input.amount());
        if (input.date()==null || amount.signum()<=0)
            throw new IllegalArgumentException("Enter a dated, positive operating expense.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM factory_operating_expenses WHERE reference=?",Integer.class,reference)==0,
            "This operating expense reference already exists.");
        store.jdbc.update("""
            INSERT INTO factory_operating_expenses (reference,expense_date,amount,description,recorded_by) VALUES (?,?,?,?,?)
            """,reference,input.date(),amount,description,user);
        store.audit(user,"OPERATING_EXPENSE_RECORDED",reference,null);
        store.lock.incrementVersion();
    }

    @Transactional
    public void reverse(String user,long id,Reason input) {
        store.lock.lockFactory();
        var actor=store.access.actor(user);
        actor.require(actor.financeReverse());
        String reason=text(input.reason(),250,"an expense reversal reason");
        var amount=one(store.jdbc.queryForList("SELECT amount FROM factory_operating_expenses WHERE id=? AND reversed_id IS NULL",
            BigDecimal.class,id),"Original operating expense");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM factory_operating_expenses WHERE reversed_id=?",Integer.class,id)==0,
            "This expense was already reversed.");
        store.jdbc.update("""
            INSERT INTO factory_operating_expenses (reference,expense_date,amount,description,recorded_by,reversed_id)
            VALUES (?,?,?,?,?,?)
            ""","REV/"+java.util.UUID.randomUUID(),store.now().toLocalDateTime().toLocalDate(),amount.negate(),reason,user,id);
        store.audit(user,"OPERATING_EXPENSE_REVERSED","Expense "+id,reason);
        store.lock.incrementVersion();
    }
}
