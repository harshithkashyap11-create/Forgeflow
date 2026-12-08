package com.forgeflow.factory;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrderLifecycleTest {
    private static final String API = "/api/v1/factory";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired FactoryStore store;
    @Autowired ObjectMapper json;

    @Test void cancellationRevalidatesAndReleasesOnlyEligibleCommitments() throws Exception {
        long order = 982;
        long stock = routedFixture(order,false);
        String path = "/orders/" + order;
        var reviewed = getImpact(path).andExpect(jsonPath("$.cancelAllowed").value(true))
            .andExpect(jsonPath("$.commitments[0].stockIds[0]").value(stock)).andReturn();
        long version = json.readTree(reviewed.getResponse().getContentAsString()).get("version").asLong();
        var nothingChanged = snapshot(order,stock);
        var cancel = Map.of("action","CANCEL","version",version,"reason","Customer withdrew");
        send("sales",path+"/lifecycle",cancel).andExpect(status().isForbidden());
        send("manager",path+"/lifecycle",Map.of("action","CANCEL","version",version-1,"reason","Stale request"))
            .andExpect(status().isConflict());
        assertThat(snapshot(order,stock)).isEqualTo(nothingChanged);
        jdbc.execute("ALTER TABLE factory_audit ADD CONSTRAINT cancel_rollback CHECK (action <> 'ORDER_CANCELLED')");
        try {
            assertThatThrownBy(() -> send("manager",path+"/lifecycle",cancel))
                .hasCauseInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE factory_audit DROP CONSTRAINT cancel_rollback");
        }
        assertThat(snapshot(order,stock)).isEqualTo(nothingChanged);
        send("manager",path+"/lifecycle",cancel).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(snapshot(order,stock)).contains("CANCELLED","AVAILABLE");
        assertThat(jdbc.queryForList("SELECT action FROM stock_movements WHERE stock_id=? ORDER BY id",String.class,stock))
            .containsExactly("RECEIPT","RESERVE","RELEASE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM routed_batch_orders WHERE order_id=?", Integer.class,order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE work_order='LIFE-982'",String.class))
            .isEqualTo("CANCELLED");
    }

    @Test void startedWorkAndSharedCommitmentsAreProtected() throws Exception {
        long shared = 984;
        long stock = routedFixture(shared,true);
        var before = snapshot(shared,stock);
        getImpact("/orders/"+shared).andExpect(jsonPath("$.cancelAllowed").value(false));
        send("manager","/orders/"+shared+"/lifecycle",Map.of("action","CANCEL","version",store.lock.version(),"reason","Shared batch"))
            .andExpect(status().isConflict());
        assertThat(snapshot(shared,stock)).isEqualTo(before);
        jdbc.update("DELETE FROM routed_batch_orders WHERE batch_id=? AND order_id=?", shared,shared+1);
        jdbc.update("UPDATE assignments SET status='IN_PROGRESS' WHERE work_order='LIFE-984'");
        getImpact("/orders/"+shared).andExpect(jsonPath("$.cancelAllowed").value(false));
        send("manager","/orders/"+shared+"/lifecycle",Map.of("action","CANCEL","version",store.lock.version(),"reason","Already started"))
            .andExpect(status().isConflict());
        assertThat(snapshot(shared,stock)).isEqualTo(before);
        // These isolated fixtures have no production clock and must not retain an active job after the check.
        jdbc.update("UPDATE assignments SET status='ASSIGNED' WHERE work_order='LIFE-984'");
    }

    @Test void closesDeliveredPaidOrdersAndRetainsTheirEvidence() throws Exception {
        long order = 990;
        routedFixture(order,false);
        jdbc.update("UPDATE stock_units SET status='CONSUMED' WHERE id=(SELECT stock_id FROM routed_batch_bars WHERE batch_id=?)",order);
        store.movement(jdbc.queryForObject("SELECT stock_id FROM routed_batch_bars WHERE batch_id=?",Long.class,order),
            null,"CONSUME","fixture");
        jdbc.update("UPDATE routed_batches SET material_status='CONSUMED' WHERE id=?",order);
        jdbc.update("UPDATE routed_batch_orders SET actual_material_cost=120 WHERE order_id=?",order);
        jdbc.update("""
            INSERT INTO routed_bar_measurements (batch_id,stock_id,reusable_mm,scrap_mm,loss_mm,inspector,measured_at)
            SELECT batch_id,stock_id,0,297,3,'fixture',CURRENT_TIMESTAMP FROM routed_batch_bars WHERE batch_id=?
            """,order);
        jdbc.update("""
            INSERT INTO routed_measured_cuts SELECT batch_id,stock_id,order_id,component_code,length_mm,quantity
            FROM routed_batch_cuts WHERE batch_id=?
            """,order);
        jdbc.update("""
            INSERT INTO quality_inspections (order_id,accepted_quantity,rejected_quantity,rework_quantity,notes,inspector,recorded_at)
            VALUES (?,1,0,0,'Fixture accepted','fixture',CURRENT_TIMESTAMP)
            """,order);
        jdbc.update("UPDATE assignments SET status='COMPLETED' WHERE work_order='LIFE-990'");
        jdbc.update("INSERT INTO production_runs (assignment_id,active_seconds) SELECT id,180 FROM assignments WHERE work_order='LIFE-990'");
        jdbc.update("UPDATE factory_orders SET status='DISPATCHED',selling_price=350,quoted_cost=200 WHERE id=?",order);
        jdbc.update("""
            INSERT INTO shipments (id,order_id,reference,quantity,status,reserved_at,shipped_at,delivered_date)
            VALUES (990,990,'LIFE-SHIP',1,'DELIVERED',TIMESTAMP '2026-12-01 09:00:00',TIMESTAMP '2026-12-01 10:00:00',DATE '2026-12-01')
            """);
        jdbc.update("INSERT INTO invoices (id,order_id,reference,status,currency,issued_date,actor) VALUES (990,990,'LIFE-INV','ISSUED','INR',DATE '2026-12-01','fixture')");
        jdbc.update("INSERT INTO invoice_lines VALUES (990,1,350)");
        String path = "/orders/"+order;
        getImpact(path).andExpect(jsonPath("$.closeAllowed").value(false)).andExpect(jsonPath("$.cancelAllowed").value(false));
        send("manager",path+"/invoices/990/payments",Map.of("reference","LIFE-PAY","amount","350.00","date","2026-12-02"))
            .andExpect(status().isCreated());
        getImpact(path).andExpect(jsonPath("$.closeAllowed").value(true));
        send("manager",path+"/lifecycle",Map.of("action","CLOSE","version",store.lock.version(),"reason","Delivered and settled"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
        long payment = jdbc.queryForObject("SELECT id FROM order_financial_records WHERE reference='LIFE-PAY'",Long.class);
        send("manager",path+"/financial-records/"+payment+"/reverse",Map.of("reason","Closed order"))
            .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE id=990",String.class)).isEqualTo("ISSUED");
        assertThat(jdbc.queryForObject("SELECT status FROM shipments WHERE id=990",String.class)).isEqualTo("DELIVERED");
    }

    private List<Object> snapshot(long order,long stock) {
        return List.of(store.lock.version(),store.order(order).status(),jdbc.queryForObject(
            "SELECT status FROM stock_units WHERE id=?",String.class,stock),jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit",Long.class));
    }

    private long routedFixture(long order,boolean shared) {
        String product = "LIFE-" + order;
        jdbc.update("INSERT INTO products (code) VALUES (?)",product);
        jdbc.update("INSERT INTO product_revisions VALUES (?,?,1,'Lifecycle product',1,'fixture')",order,product);
        jdbc.update("INSERT INTO product_components VALUES (?,'PART',1,'LIFEMAT','GRADE','PROFILE',900,1,100)",order);
        insertOrder(order,order);
        jdbc.update("INSERT INTO order_selection_reviews (id,planning_version,algorithm,proposed_by,proposed_epoch,result_json) VALUES (?,0,'TEST','fixture',1,'{}')",order);
        jdbc.update("INSERT INTO routed_batches (id,kerf_mm,material_status) VALUES (?,3,'RESERVED')",order);
        jdbc.update("INSERT INTO routed_batch_orders (batch_id,order_id) VALUES (?,?)",order,order);
        if (shared) {
            insertOrder(order+1,order);
            jdbc.update("INSERT INTO routed_batch_orders (batch_id,order_id) VALUES (?,?)",order,order+1);
        }
        long stock = store.nextStock();
        jdbc.update("""
            INSERT INTO stock_units (id,material,origin_ref,length_mm,cost,status,grade,profile)
            VALUES (?,'LIFEMAT',?,1200,120,'RESERVED','GRADE','PROFILE')
            """,stock,product);
        store.movement(stock,null,"RECEIPT","fixture");
        store.movement(stock,null,"RESERVE","fixture");
        jdbc.update("INSERT INTO routed_batch_bars (batch_id,stock_id,planned_tail_mm) VALUES (?,?,297)",order,stock);
        jdbc.update("INSERT INTO routed_batch_cuts VALUES (?,?,?,'PART',900,1)",order,stock,order);
        jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,'CUTTING',1)",product,product);
        jdbc.update("INSERT INTO routed_jobs VALUES (?,?,?,'CUT')",product,order,order);
        jdbc.update("""
            INSERT INTO assignments (work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by,start_epoch,end_epoch)
            VALUES (?,1,1,TIMESTAMP '2026-12-01 09:00:00',TIMESTAMP '2026-12-01 10:00:00','ASSIGNED','fixture',1796095800,1796099400)
            """,product);
        return stock;
    }

    private void insertOrder(long id,long revision) {
        jdbc.update("INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status) VALUES (?,'Lifecycle fixture','LIFEMAT',900,1,'PLANNED')",id);
        jdbc.update("INSERT INTO product_order_specs VALUES (?,?,DATE '2027-01-01')",id,revision);
    }

    private ResultActions getImpact(String path) throws Exception {
        return mvc.perform(get(API+path+"/impact").with(httpBasic("manager","forgeflow-demo"))).andExpect(status().isOk());
    }

    private ResultActions send(String user,String path,Object body) throws Exception {
        return mvc.perform(post(API+path).with(httpBasic(user,"forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(body)));
    }
}
