package com.forgeflow.factory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class Billing {
    record Issue(String reference, int quantity) {}
    record Payment(String reference, BigDecimal amount, LocalDate date) {}
    record Allocation(long paymentId, BigDecimal amount) {}
    record Invoice(long id, String reference, String status, LocalDate issuedDate, String currency, int quantity,
                   BigDecimal total, BigDecimal allocated, BigDecimal outstanding) {}
    record Summary(int delivered, int invoiced, int pending, BigDecimal recognizedRevenue, BigDecimal receivables,
                   List<Invoice> invoices, List<Map<String,Object>> unallocatedPayments) {}

    private final FactoryStore store;
    private final OrdersService orders;
    private final Fulfilment fulfilment;

    Billing(FactoryStore store, OrdersService orders, Fulfilment fulfilment) {
        this.store = store;
        this.orders = orders;
        this.fulfilment = fulfilment;
    }

    Summary view(String user, long orderId) {
        var actor = store.access.actor(user);
        actor.require(actor.financeView());
        return summary(orderId);
    }

    @Transactional
    public Summary issue(String user,long orderId,Issue input) {
        String reference = text(input.reference(),100,"a unique invoice reference");
        if (input.quantity()<1) throw new IllegalArgumentException("Invoice a positive number of delivered units.");
        store.lock.lockFactory();
        authorize(user,false);
        var order = store.requireOpenOrder(orderId);
        var existing = summary(orderId);
        state(input.quantity()<=existing.pending() && order.sellingPrice()!=null,"Invoice quantity exceeds delivered, uninvoiced units.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM invoices WHERE reference=?",Integer.class,reference)==0,
            "This invoice reference already exists.");
        BigDecimal cumulative = order.sellingPrice().multiply(BigDecimal.valueOf(existing.invoiced()+input.quantity()))
            .divide(BigDecimal.valueOf(order.quantity()),2,RoundingMode.HALF_UP);
        BigDecimal amount = cumulative.subtract(existing.recognizedRevenue());
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM invoices",Long.class);
        store.jdbc.update("""
            INSERT INTO invoices (id,order_id,reference,status,currency,issued_date,actor)
            VALUES (?,?,?,'ISSUED',?,?,?)
            """,id,orderId,reference,store.profile.operatingContext().currency(),store.now().toLocalDateTime().toLocalDate(),user);
        store.jdbc.update("INSERT INTO invoice_lines (invoice_id,quantity,line_amount) VALUES (?,?,?)",id,input.quantity(),amount);
        audit(user,"INVOICE_ISSUED",id,reference);
        return summary(orderId);
    }

    @Transactional
    public Summary pay(String user,long order,long invoiceId,Payment input) {
        BigDecimal amount = money(input.amount());
        store.lock.lockFactory();
        authorize(user,false);
        store.requireOpenOrder(order);
        requireAllocationRoom(order,invoiceId,amount);
        long payment = orders.financialRecord(user,order,new FinancialInput("PAYMENT",amount,input.date(),input.reference())).get("id");
        return allocate(user,order,invoiceId,new Allocation(payment,amount));
    }

    @Transactional
    public Summary allocate(String user,long order,long invoiceId,Allocation input) {
        BigDecimal amount = money(input.amount());
        store.lock.lockFactory();
        authorize(user,false);
        store.requireOpenOrder(order);
        requireAllocationRoom(order,invoiceId,amount);
        var available = one(store.jdbc.queryForList("""
            SELECT p.amount-COALESCE((SELECT SUM(a.amount) FROM invoice_payment_allocations a WHERE a.payment_id=p.id),0)
            FROM order_financial_records p WHERE p.id=? AND p.order_id=? AND p.kind='PAYMENT' AND p.reversed_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=p.id)
            """,BigDecimal.class,input.paymentId(),order),"Available original payment");
        state(amount.compareTo(available)<=0,"Allocation exceeds the payment's unallocated amount.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM invoice_payment_allocations WHERE invoice_id=? AND payment_id=?",
            Integer.class,invoiceId,input.paymentId())==0,"This payment already has an allocation to the invoice.");
        store.jdbc.update("""
            INSERT INTO invoice_payment_allocations (invoice_id,payment_id,amount,actor,allocated_at) VALUES (?,?,?,?,?)
            """,invoiceId,input.paymentId(),amount,user,store.now());
        audit(user,"INVOICE_PAYMENT_ALLOCATED",invoiceId,"Payment " + input.paymentId());
        return summary(order);
    }

    @Transactional
    public Summary reverse(String user,long order,long invoiceId,Reason input) {
        String reason = text(input.reason(),250,"an invoice reversal reason");
        store.lock.lockFactory();
        authorize(user,true);
        store.requireOpenOrder(order);
        var issued = invoices(order).stream().filter(row -> "ISSUED".equals(row.status())).findFirst();
        state(issued.isPresent() && issued.get().id()==invoiceId,"Reverse the latest issued invoice first.");
        state(issued.get().allocated().signum()==0,"Reverse allocated payments before reversing the invoice.");
        store.jdbc.update("UPDATE invoices SET status='REVERSED',reversed_by=?,reversal_reason=? WHERE id=?",user,reason,invoiceId);
        audit(user,"INVOICE_REVERSED",invoiceId,reason);
        return summary(order);
    }

    private List<Map<String,Object>> unallocatedPayments(long order) {
        return store.jdbc.queryForList("""
            SELECT p.id,p.reference,p.amount-COALESCE((SELECT SUM(a.amount) FROM invoice_payment_allocations a WHERE a.payment_id=p.id),0) AS remainder
            FROM order_financial_records p WHERE p.order_id=? AND p.kind='PAYMENT' AND p.reversed_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=p.id)
            ORDER BY p.id
            """,order);
    }

    private Summary summary(long orderId) {
        int delivered = fulfilment.summary(orderId).delivered();
        var invoices = invoices(orderId);
        var issued = invoices.stream().filter(row -> row.status().equals("ISSUED")).toList();
        int invoiced = issued.stream().mapToInt(Invoice::quantity).sum();
        var revenue = issued.stream().map(Invoice::total).reduce(BigDecimal.ZERO,BigDecimal::add);
        var receivables = issued.stream().map(Invoice::outstanding).reduce(BigDecimal.ZERO,BigDecimal::add);
        var unallocated = unallocatedPayments(orderId);
        return new Summary(delivered,invoiced,delivered-invoiced,revenue,receivables,invoices,
            unallocated.stream().filter(row -> ((BigDecimal)row.get("REMAINDER")).signum()>0).toList());
    }

    private List<Invoice> invoices(long order) {
        return store.jdbc.query("""
            SELECT i.id,i.reference,i.status,i.issued_date,i.currency,l.quantity,l.line_amount,
                COALESCE((SELECT SUM(a.amount) FROM invoice_payment_allocations a WHERE a.invoice_id=i.id AND NOT EXISTS
                  (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=a.payment_id)),0) AS allocated
            FROM invoices i JOIN invoice_lines l ON l.invoice_id=i.id WHERE i.order_id=? ORDER BY i.id DESC
            """,(r,n)-> {
            var total=r.getBigDecimal(7);
            var allocated=r.getBigDecimal(8);
            return new Invoice(r.getLong(1),r.getString(2),r.getString(3),r.getDate(4).toLocalDate(),r.getString(5),
                r.getInt(6),total,allocated,"ISSUED".equals(r.getString(3)) ? total.subtract(allocated) : BigDecimal.ZERO);
        },order);
    }

    private void requireAllocationRoom(long order,long id,BigDecimal amount) {
        var invoice = one(invoices(order).stream().filter(row -> row.id()==id).toList(),"Invoice");
        state(invoice.status().equals("ISSUED") && amount.signum()>0 && amount.compareTo(invoice.outstanding())<=0,
            "Payment allocation must be positive and within the active invoice balance.");
    }

    private void authorize(String user,boolean reversal) {
        var actor = store.access.actor(user);
        actor.require(reversal ? actor.financeReverse() : actor.financeRecord());
    }

    private void audit(String user,String action,long invoice,String note) {
        store.audit(user,action,"Invoice "+invoice,note);
        store.lock.incrementVersion();
    }
}
