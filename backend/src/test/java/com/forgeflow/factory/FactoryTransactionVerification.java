package com.forgeflow.factory;

import com.forgeflow.factorytime.FactoryTime;
import java.time.Instant;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.forgeflow.algorithms.StockCutting;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static com.forgeflow.factory.FactoryRecords.*;

/** Shared executable verification; each subclass chooses its database and safety guard. */
abstract class FactoryTransactionVerification {
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean FactoryTime time;
    @Autowired OrdersService orders;
    @Autowired InventoryPlanningService inventory;
    @Autowired ProductionService production;
    @Autowired RepairProposalService repairs;
    @Autowired AssignmentService assignments;
    private String tag;
    abstract void verifyTestDatabase();
    @BeforeEach void setupVerification() {
        verifyTestDatabase();
        tag = UUID.randomUUID().toString().replace("-", "").substring(0,12).toUpperCase();
    }
    long order(String material, int length, int count) {
        long id = orders.enquire("manager",new Enquiry("Verification " + tag,material,length,count)).get("id");
        orders.quote("manager",id,new Quote(new BigDecimal("2500.00"),new BigDecimal("1200.00")));
        orders.approve("manager",id);
        return id;
    }
    long receive(String material, int count) {
        return ((Number)inventory.receive("manager",new Receipt(material,"TEST-"+tag,6000,count,new BigDecimal("600.00"),"RECEIPT-"+tag+"-"+material)).get("firstStockId")).longValue();
    }
    long propose(long order) {
        var request = new Proposal(List.of(order),3,StockCutting.Strategy.FIRST_FIT);
        var input=inventory.input(request);
        return inventory.save("manager",request,input,inventory.calculate(request,input,null)).plan().id();
    }
    boolean approve(CountDownLatch gate,long plan) throws Exception {
        gate.await();
        try { inventory.approve("manager",plan); return true; }
        catch (ResponseStatusException expected) { return false; }
    }
    @Test void receiptReplayCommitsExactlyOneSetOfUnits() throws Exception {
        String material = "R" + tag;
        var receipt = new Receipt(material, "LOT-" + tag, 6000, 2, new BigDecimal("600.00"), "OP-" + tag);
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<java.util.Map<String, Object>> submit = () -> {
                gate.await();
                return inventory.receive("manager", receipt);
            };
            var first = pool.submit(submit);
            var retry = pool.submit(submit);
            gate.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(retry.get(20, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE material=?", Integer.class, material)).isEqualTo(2);
        var changed = new Receipt(material, receipt.origin(), 6000, 1, receipt.unitCost(), receipt.receiptReference());
        assertThatThrownBy(() -> inventory.receive("manager", changed)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void competingReservationsCommitOnceAndReleaseReconciles() throws Exception {
        String material="V"+tag;
        long a=order(material,3000,1), b=order(material,3000,1), stock=receive(material,1);
        long first=propose(a), second=propose(b);
        var gate=new CountDownLatch(1);
        boolean left, right;
        try (var pool=Executors.newFixedThreadPool(2)) {
            var x=pool.submit(()->approve(gate,first)); var y=pool.submit(()->approve(gate,second));
            gate.countDown(); left=x.get(20,TimeUnit.SECONDS); right=y.get(20,TimeUnit.SECONDS);
        }
        assertThat(left ^ right).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE stock_id=? AND action='RESERVE'",Integer.class,stock)).isEqualTo(1);
        inventory.cancel("manager",left?first:second,new Reason("Verification release"));
        assertThat(jdbc.queryForObject("SELECT status FROM stock_units WHERE id=?",String.class,stock)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForList("SELECT action FROM stock_movements WHERE stock_id=? ORDER BY id",String.class,stock)).containsExactly("RECEIPT","RESERVE","RELEASE");
    }
    @Test void auditFailureRollsBackLedgerAndPlanningVersion() {
        long id=order("F"+tag,1000,1);
        long version=jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class);
        String constraint="FV"+tag;
        jdbc.execute("ALTER TABLE factory_audit ADD CONSTRAINT " + constraint + " CHECK (action <> 'FINANCIAL_RECORDED' OR subject <> 'Order " + id + "')");
        try {
            assertThatThrownBy(()->orders.financialRecord("manager",id,new FinancialInput("PAYMENT",new BigDecimal("10.00"),LocalDate.of(2027,1,12),"ROLL-"+tag)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally { jdbc.execute("ALTER TABLE factory_audit DROP CONSTRAINT " + constraint); }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_financial_records WHERE order_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class)).isEqualTo(version);
    }
    @Test void repairPublicationCompetesUsingSeparateTransactions() throws Exception {
        String code="VR"+tag;
        long plan=jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_plans",Long.class);
        long audit=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM factory_audit",Long.class);
        try {
            jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,'CUTTING',1)",code,"Verification");
            jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (?,'PUBLISHED','FIRST_FIT',0,3,?)",plan,code);
            var start=LocalDateTime.of(2037,1,12,10,0);
            assignments.create(new AssignmentRequest(code,1L,1L,start,start.plusHours(1)),"manager");
            var draft=repairs.preview("manager",new RepairProposalService.Request("MACHINE",1L,null,start.minusHours(1),start.plusHours(8),"Verification repair"));
            assertThat(draft.moved()).isEqualTo(1);
            var gate=new CountDownLatch(1);
            try (var pool=Executors.newFixedThreadPool(2)) {
                Callable<Boolean> action=()->{ gate.await(); try { repairs.publish("manager",draft.id()); return true; } catch (ResponseStatusException expected) { return false; } };
                var a=pool.submit(action); var b=pool.submit(action); gate.countDown();
                assertThat((a.get(20,TimeUnit.SECONDS)?1:0)+(b.get(20,TimeUnit.SECONDS)?1:0)).isEqualTo(1);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order=? AND status='ASSIGNED'",Integer.class,code)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order=? AND status='REPLACED'",Integer.class,code)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM assignment_audit WHERE work_order=?",code);
            jdbc.update("DELETE FROM assignments WHERE work_order=?",code);
            jdbc.update("DELETE FROM factory_audit WHERE id>? AND actor='manager' AND action IN ('REPAIR_REPLACEMENT','SCHEDULE_REPAIR')",audit);
            jdbc.update("DELETE FROM factory_plans WHERE id=? AND work_order=?",plan,code);
            jdbc.update("DELETE FROM work_orders WHERE code=?",code);
        }
    }

    @Test void consumedStockRemnantReturnAndMoneyReconcile() {
        String material="J"+tag;
        long id=order(material,2800,2), stock=receive(material,1);
        long plan=propose(id);
        inventory.approve("manager",plan); inventory.publish("manager",plan);
        var start=LocalDateTime.of(2038,1,12,12,0);
        long job=production.assign("manager",plan,new Schedule(1,1,start,start.plusHours(1))).id();
        var payment = new FinancialInput("PAYMENT",new BigDecimal("1000.00"),LocalDate.of(2038,1,12),"PAY-"+tag);
        long paymentId = orders.financialRecord("manager",id,payment).get("id");
        assertThatThrownBy(() -> orders.financialRecord("manager",id,payment)).isInstanceOf(ResponseStatusException.class);
        orders.financialRecord("manager",id,new FinancialInput("EXPENSE",new BigDecimal("150.00"),LocalDate.of(2038,1,12),"EXP-"+tag));
        org.mockito.Mockito.doReturn(time.instant(start)).when(time).nowInstant();
        production.transition("worker",job,"start"); production.transition("worker",job,"complete");
        orders.inspect("manager",id,new Inspection(2,"Verification")); orders.dispatch("manager",id,new Dispatch("SHIP-"+tag));
        var cost=orders.cost("manager",id);
        assertThat(cost.actualMaterialCost()).isEqualByComparingTo("560.60");
        assertThat(cost.paymentsReceived()).isEqualByComparingTo("1000.00");
        assertThat(cost.recordedExpenses()).isEqualByComparingTo("150.00");
        assertThat(cost.modeledContribution()).isEqualByComparingTo(new BigDecimal("1789.40").subtract(cost.actualConversionCost()));
        orders.reverseFinancial("manager",id,paymentId,new Reason("Verification correction"));
        var corrected=orders.cost("manager",id);
        assertThat(corrected.paymentsReceived()).isEqualByComparingTo("0.00");
        assertThat(corrected.modeledContribution()).isEqualByComparingTo(cost.modeledContribution());
        assertThatThrownBy(() -> orders.reverseFinancial("manager",id,paymentId,new Reason("Duplicate"))).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT length_mm FROM stock_units WHERE parent_id=?",Integer.class,stock)).isEqualTo(394);
        assertThat(jdbc.queryForObject("SELECT cost FROM stock_units WHERE parent_id=?",BigDecimal.class,stock)).isEqualByComparingTo("39.40");
        long returned=receive("R"+tag,1);
        inventory.returnToSupplier("manager",returned,new StockReturn("RET-"+tag,"Verification"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_returns WHERE stock_id=?",Integer.class,returned)).isEqualTo(1);
        assertThat(inventory.input(new Proposal(List.of(order("R"+tag,1000,1)),3,StockCutting.Strategy.FIRST_FIT)).stock()).isEmpty();
    }
}
