package com.forgeflow.factory;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MeasuredCutReplacementTest {
    private static final long BATCH = 961;
    private static final String API = "/api/v1/factory";
    @Autowired JdbcTemplate jdbc;
    @Autowired FactoryStore store;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void blockedAssemblyAndConcurrentRetriesPreserveMeasuredLengthAndCost() throws Exception {
        var fixture = seed();
        long cutJob = fixture.cutting(), assembly = fixture.assembly();
        send("worker", "/jobs/" + cutJob + "/transition/start", Map.of()).andExpect(status().isOk());
        String bar = "/jobs/" + cutJob + "/material/" + fixture.original();
        var accepted = Map.of("orderId", BATCH, "component", "PART", "length", 1000, "quantity", 1);
        var rejected = Map.of("orderId", BATCH, "component", "PART", "length", 950, "quantity", 1, "reason", "Measured short");
        var input = Map.of("reusableMm", 544, "scrapMm", 0, "lossMm", 6, "outputs", List.of(accepted),
            "rejected", List.of(rejected));
        send("supervisor", bar, input).andExpect(status().isOk()).andExpect(jsonPath("$.rejected[0].length").value(950));
        send("worker", bar, input).andExpect(status().isOk());
        assertThat(count("routed_rejected_cuts")).isEqualTo(1);
        send("worker", "/jobs/" + cutJob + "/transition/complete", Map.of()).andExpect(status().isConflict());
        send("supervisor", "/jobs/" + assembly + "/transition/start", Map.of()).andExpect(status().isConflict());
        String replacement = "/routed-batches/" + BATCH + "/replacement";
        var review = mvc.perform(get(API + replacement).with(httpBasic("manager","forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.needs[0].quantity").value(1)).andReturn();
        long version = json.readTree(review.getResponse().getContentAsString()).path("version").asLong();
        var approval = Map.of("version", version, "reason", "Replace the short component");
        send("worker", replacement, approval).andExpect(status().isForbidden());

        jdbc.execute("ALTER TABLE stock_movements ADD CONSTRAINT replacement_rollback CHECK (action<>'RESERVE' OR stock_id<>" + fixture.replacement() + ")");
        try {
            assertThatThrownBy(() -> send("manager", replacement, approval)).hasCauseInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE stock_movements DROP CONSTRAINT replacement_rollback");
        }
        assertThat(count("routed_replacement_plans")).isZero();
        assertThat(store.lock.version()).isEqualTo(version);
        assertThat(stockState(fixture.replacement())).isEqualTo("AVAILABLE");

        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = List.of(1,2).stream().map(i -> pool.submit(() -> {
                gate.await();
                return json.readTree(send("manager", replacement, approval).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString()).path("id").asLong();
            })).toList();
            gate.countDown();
            assertThat(requests.getFirst().get(15,TimeUnit.SECONDS)).isEqualTo(requests.getLast().get(15,TimeUnit.SECONDS));
        }
        assertThat(count("routed_replacement_plans")).isEqualTo(1);
        assertThat(stockState(fixture.replacement())).isEqualTo("RESERVED");
        send("worker", "/jobs/" + cutJob + "/material/" + fixture.replacement(),
            Map.of("reusableMm",197,"scrapMm",0,"lossMm",3,"outputs",List.of(accepted))).andExpect(status().isOk());
        send("worker", "/jobs/" + cutJob + "/transition/complete", Map.of()).andExpect(status().isOk());
        send("worker", bar, input).andExpect(status().isOk());
        assertThat(stockState(fixture.original())).isEqualTo("CONSUMED");
        assertThat(stockState(fixture.replacement())).isEqualTo("CONSUMED");
        assertThat(jdbc.queryForObject("SELECT actual_material_cost FROM routed_batch_orders WHERE batch_id=?",BigDecimal.class,BATCH))
            .isEqualByComparingTo("295.90");
        assertThat(jdbc.queryForObject("SELECT SUM(cost) FROM stock_units WHERE parent_id IN (?,?)",
            BigDecimal.class,fixture.original(),fixture.replacement())).isEqualByComparingTo("74.10");
        send("supervisor", "/jobs/" + assembly + "/transition/start", Map.of()).andExpect(status().isOk());
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private String stockState(long stock) {
        return jdbc.queryForObject("SELECT status FROM stock_units WHERE id=?",String.class,stock);
    }

    private org.springframework.test.web.servlet.ResultActions send(String user, String path, Object body) throws Exception {
        return mvc.perform(post(API + path).with(httpBasic(user,"forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private record Fixture(long original, long replacement, long cutting, long assembly) {}

    private Fixture seed() {
        jdbc.update("INSERT INTO products (code) VALUES ('REPLACE-FRAME')");
        jdbc.update("INSERT INTO product_revisions VALUES (961,'REPLACE-FRAME',1,'Replacement frame',1,'fixture')");
        jdbc.update("INSERT INTO product_components VALUES (961,'PART',1,'REPLACE-MAT','GRADE','PROFILE',1000,2,100)");
        jdbc.update("INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status) VALUES (961,'Replacement fixture','REPLACE-MAT',1000,1,'PLANNED')");
        jdbc.update("INSERT INTO product_order_specs VALUES (961,961,DATE '2036-01-01')");
        jdbc.update("""
            INSERT INTO order_selection_reviews (id,planning_version,algorithm,proposed_by,proposed_epoch,result_json)
            VALUES (961,0,'TEST','fixture',1,'{}')
            """);
        jdbc.update("INSERT INTO routed_batches (id,kerf_mm,material_status) VALUES (961,3,'RESERVED')");
        jdbc.update("INSERT INTO routed_batch_orders (batch_id,order_id) VALUES (961,961)");
        long original = stock(2500, "250.00", "ORIGINAL", "RESERVED");
        long replacement = stock(1200, "120.00", "REPLACEMENT", "AVAILABLE");
        store.movement(original,null,"RESERVE","fixture");
        jdbc.update("INSERT INTO routed_batch_bars (batch_id,stock_id,planned_tail_mm) VALUES (961,?,494)", original);
        jdbc.update("INSERT INTO routed_batch_cuts VALUES (961,?,961,'PART',1000,2)", original);
        long cutting = job("REPLACE-CUT","CUT","CUTTING",1);
        long assembly = job("REPLACE-ASSY","ASSY","ASSEMBLY",2);
        jdbc.update("INSERT INTO routed_job_dependencies VALUES ('REPLACE-ASSY','REPLACE-CUT')");
        return new Fixture(original, replacement, cutting, assembly);
    }

    private long stock(int length, String cost, String lot, String status) {
        long id = store.nextStock();
        jdbc.update("""
            INSERT INTO stock_units (id,material,origin_ref,length_mm,cost,status,grade,profile)
            VALUES (?,'REPLACE-MAT',?,?,?,?,'GRADE','PROFILE')
            """, id, lot, length, new BigDecimal(cost), status);
        store.movement(id,null,"RECEIPT","fixture");
        return id;
    }

    private long job(String workOrder, String operation, String skill, int employee) {
        jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,?,1)", workOrder,workOrder,skill);
        jdbc.update("INSERT INTO routed_jobs VALUES (?,961,961,?)",workOrder,operation);
        jdbc.update("""
            INSERT INTO assignments (work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by,start_epoch,end_epoch)
            VALUES (?,?,?,TIMESTAMP '2026-01-07 09:00:00',TIMESTAMP '2026-01-07 10:00:00','ASSIGNED','fixture',1767756600,1767760200)
            """,workOrder,employee,employee);
        return jdbc.queryForObject("SELECT id FROM assignments WHERE work_order=?",Long.class,workOrder);
    }
}
