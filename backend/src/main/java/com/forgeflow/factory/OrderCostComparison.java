package com.forgeflow.factory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryRecords.*;

@Service
class OrderCostComparison {
    record Component(String name, BigDecimal estimated, BigDecimal recorded, BigDecimal variance, String state) {}
    record OrderBasis(int orderedUnits, BigDecimal estimatedDirectCost, BigDecimal recordedDirectCost, BigDecimal variance) {}
    record DeliveryBasis(int units, BigDecimal estimatedDirectCost, BigDecimal recordedDirectCost, BigDecimal variance) {}
    record MaterialEntry(String source, long id, BigDecimal charged) {}
    record RunEntry(long id, String workOrder, long seconds, Long rateRevision, BigDecimal labourRate, BigDecimal machineRate) {}
    record ExpenseEntry(long id, String reference, LocalDate date, BigDecimal amount, Long reversedId) {}
    record Sources(List<MaterialEntry> material, List<RunEntry> runs, List<ExpenseEntry> expenses) {}
    record Comparison(Cost totals, Instant asOf, Integer quoteVersion, OrderBasis fullOrder, DeliveryBasis delivered,
                      List<Component> components, Sources sources) {}

    private final FactoryStore store;
    private final OrdersService orders;
    private final ProductEnquiries enquiries;

    OrderCostComparison(FactoryStore store, OrdersService orders, ProductEnquiries enquiries) {
        this.store = store;
        this.orders = orders;
        this.enquiries = enquiries;
    }

    @Transactional(readOnly = true)
    public Comparison read(String user, long id) {
        Instant asOf = store.nowInstant();
        var cost = orders.cost(user, id);
        var order = store.order(id);
        var quote = enquiries.quotations(id).stream().findFirst().orElse(null);
        var sources = sources(id);
        int delivered = store.jdbc.queryForObject("""
            SELECT COALESCE(SUM(quantity),0) FROM shipments WHERE order_id=? AND status='DELIVERED'
            """, Integer.class, id);
        boolean partialConversion = !OrdersService.productionComplete(order) && cost.actualConversionCost() != null;
        boolean expenseOutstanding = quote != null && quote.otherDirectCost().signum() > 0 && sources.expenses().isEmpty();
        var components = List.of(
            component("Material", quote == null ? null : quote.materialCost(), cost.actualMaterialCost(), false),
            component("Labour", quote == null ? null : quote.labourCost(), cost.actualLabourCost(), partialConversion),
            component("Machine", quote == null ? null : quote.machineCost(), cost.actualMachineCost(), partialConversion),
            component("Other direct", quote == null ? null : quote.otherDirectCost(),
                expenseOutstanding ? null : cost.recordedExpenses(), false));
        var estimated = cost.estimatedOrderCost();
        var recorded = cost.actualDirectCost();
        var full = new OrderBasis(order.quantity(), estimated, recorded, variance(estimated, recorded));
        var deliveredEstimate = delivered == 0 ? null : share(estimated, delivered, order.quantity());
        var deliveredActual = delivered == 0 ? null : share(recorded, delivered, order.quantity());
        var allocation = new DeliveryBasis(delivered, deliveredEstimate, deliveredActual, variance(deliveredEstimate, deliveredActual));
        return new Comparison(cost, asOf, quote == null ? null : quote.version(), full, allocation, components, sources);
    }

    private Component component(String name, BigDecimal estimated, BigDecimal recorded, boolean partial) {
        String state = partial ? "PARTIAL" : recorded == null ? "PENDING" : estimated == null ? "ESTIMATE_UNAVAILABLE" : "RECORDED";
        return new Component(name, estimated, recorded, partial ? null : variance(estimated, recorded), state);
    }

    private Sources sources(long id) {
        var material = store.jdbc.query("""
            SELECT 'Routed batch',batch_id,actual_material_cost FROM routed_batch_orders
            WHERE order_id=? AND actual_material_cost IS NOT NULL
            UNION ALL
            SELECT 'Cutting plan',plan_id,actual_material_cost FROM plan_orders
            WHERE order_id=? AND actual_material_cost IS NOT NULL
            """, (r,n) -> new MaterialEntry(r.getString(1), r.getLong(2), r.getBigDecimal(3)), id, id);
        var runs = store.jdbc.query("""
            SELECT a.id,a.work_order,r.active_seconds,r.rate_revision,COALESCE(c.labour_rate,600),COALESCE(c.machine_rate,0)
            FROM assignments a JOIN production_runs r ON r.assignment_id=a.id
            LEFT JOIN factory_profile_revisions c ON c.revision=r.rate_revision
            WHERE a.status='COMPLETED' AND (
                EXISTS (SELECT 1 FROM routed_jobs j WHERE j.work_order=a.work_order AND j.order_id=?)
                OR EXISTS (SELECT 1 FROM factory_plans p JOIN plan_orders o ON o.plan_id=p.id
                    WHERE p.work_order=a.work_order AND p.status='CONSUMED' AND o.order_id=?)
            ) ORDER BY a.id
            """, (r,n) -> new RunEntry(r.getLong(1), r.getString(2), r.getLong(3), r.getObject(4, Long.class),
                r.getBigDecimal(5), r.getBigDecimal(6)), id, id);
        var expenses = store.jdbc.query("""
            SELECT id,reference,record_date,amount,reversed_id FROM order_financial_records
            WHERE order_id=? AND kind='EXPENSE' ORDER BY id
            """, (r,n) -> new ExpenseEntry(r.getLong(1), r.getString(2), r.getDate(3).toLocalDate(),
                r.getBigDecimal(4), r.getObject(5, Long.class)), id);
        return new Sources(material, runs, expenses);
    }

    static BigDecimal share(BigDecimal value, int quantity, int total) {
        return value == null ? null : value.multiply(BigDecimal.valueOf(quantity))
            .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal variance(BigDecimal planned, BigDecimal recorded) {
        return planned == null || recorded == null ? null : recorded.subtract(planned);
    }
}
