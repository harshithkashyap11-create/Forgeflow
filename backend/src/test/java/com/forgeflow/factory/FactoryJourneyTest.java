package com.forgeflow.factory;

import com.forgeflow.factorytime.FactoryTime;
import java.time.Instant;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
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
class FactoryJourneyTest {
    private static final String PASSWORD = "forgeflow-demo";
    @Autowired MockMvc mvc;
    @MockitoSpyBean FactoryTime time;
    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryPlanningService inventory;
    @Autowired ObjectMapper json;

    @Test
    void completesOrderAndReconcilesOriginalStockKerfRemnantAndCost() throws Exception {
        long order = order("FULL", 2800, 2);
        var receipt = send("inventory", "/stock", receipt("FULL", 1)).andExpect(status().isCreated());
        long stock = field(receipt, "firstStockId");
        var plan = plan(List.of(order));
        send("manager", "/plans/" + plan + "/approve", Map.of()).andExpect(status().isOk());

        send("manager", "/plans/" + plan + "/publish", Map.of()).andExpect(status().isOk());
        send("manager", "/plans/" + plan + "/assign", schedule("11:00", "12:00"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.suggestedStart").value("2027-01-12T12:00:00"));
        long job = field(send("manager", "/plans/" + plan + "/assign", schedule("12:00", "13:00"))
            .andExpect(status().isCreated()), "id");
        send("sales", "/jobs/" + job + "/transition/start", Map.of()).andExpect(status().isForbidden());
        send("worker", "/jobs/" + job + "/transition/complete", Map.of()).andExpect(status().isConflict());
        setTimeToSlotStart(job);
        send("worker", "/jobs/" + job + "/transition/start", Map.of()).andExpect(status().isOk());
        send("worker", "/jobs/" + job + "/transition/pause", Map.of()).andExpect(status().isOk());
        send("worker", "/jobs/" + job + "/transition/resume", Map.of()).andExpect(status().isOk());
        send("manager", "/plans/" + plan + "/cancel", Map.of("reason", "Test cancellation"))
            .andExpect(status().isConflict());
        send("worker", "/jobs/" + job + "/transition/complete", Map.of()).andExpect(status().isOk());
        send("dispatch", "/orders/" + order + "/dispatch", Map.of("reference", "SHIP-FULL"))
            .andExpect(status().isConflict());
        send("supervisor", "/orders/" + order + "/inspect", Map.of("acceptedQuantity", 2, "notes", "Dimensions pass"))
            .andExpect(status().isNoContent());
        send("dispatch", "/orders/" + order + "/dispatch", Map.of("reference", "SHIP-FULL"))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/factory/orders/" + order + "/cost").with(httpBasic("executive", PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.actualMaterialUsedMm").value(5606))
            .andExpect(jsonPath("$.actualKerfMm").value(6)).andExpect(jsonPath("$.actualMaterialCost").value(560.60));
        assertThat(jdbc.queryForObject("SELECT length_mm FROM stock_units WHERE parent_id=?", Integer.class, stock)).isEqualTo(394);
        assertThat(jdbc.queryForObject("SELECT cost FROM stock_units WHERE parent_id=?", BigDecimal.class, stock))
            .isEqualByComparingTo("39.40");
        assertThat(jdbc.queryForList("SELECT action FROM stock_movements WHERE stock_id=? ORDER BY id", String.class, stock))
            .containsExactly("RECEIPT", "RESERVE", "CONSUME");
        long remnantDemand = order("FULL", 350, 1);
        send("manager", "/plans", Map.of("orderIds", List.of(remnantDemand), "kerfMm", 3, "strategy", "FIRST_FIT"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.bars[0].stockLength").value(394));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void approvedRemnantThresholdSurvivesLaterConfigurationChanges() throws Exception {
        jdbc.update("""
            INSERT INTO factory_profile_revisions (name,address,currency,operating_status,remnant_min_mm,effective_epoch,actor)
            VALUES ('Fictional Works','Test address','INR','ACTIVE',500,1,'test')
            """);
        long order = order("THRESHOLD", 2800, 2);
        long stock = field(send("inventory", "/stock", receipt("THRESHOLD", 1)), "firstStockId");
        long plan = plan(List.of(order));
        send("manager", "/plans/" + plan + "/approve", Map.of()).andExpect(status().isOk());
        send("manager", "/plans/" + plan + "/publish", Map.of()).andExpect(status().isOk());
        jdbc.update("""
            INSERT INTO factory_profile_revisions (name,address,currency,operating_status,remnant_min_mm,effective_epoch,actor)
            VALUES ('Fictional Works','Test address','INR','ACTIVE',100,2,'test')
            """);
        long job = field(send("manager", "/plans/" + plan + "/assign", Map.of("employeeId",1,"machineId",1,"start","2027-01-13T15:00:00","end","2027-01-13T16:00:00"))
            .andExpect(status().isCreated()), "id");
        setTimeToSlotStart(job);
        send("worker", "/jobs/" + job + "/transition/start", Map.of()).andExpect(status().isOk());
        send("worker", "/jobs/" + job + "/transition/complete", Map.of()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT length_mm FROM cutting_scrap WHERE stock_id=?", Integer.class, stock)).isEqualTo(394);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE parent_id=?", Integer.class, stock)).isZero();
        assertThat(jdbc.queryForObject("SELECT actual_material_cost FROM plan_orders WHERE plan_id=?", BigDecimal.class, plan))
            .isEqualByComparingTo("600.00");
    }

    @Test
    void concurrentProposalsCompeteForOneUnitAndCancellationReleasesIt() throws Exception {
        long a = order("RACE", 3000, 1);
        long b = order("RACE", 3000, 1);
        long stock = field(send("inventory", "/stock", receipt("RACE", 1)), "firstStockId");
        long first = plan(List.of(a));
        long second = plan(List.of(b));
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> raceApprove(first, gate));
            var right = pool.submit(() -> raceApprove(second, gate));
            gate.countDown();
            boolean firstWon = left.get(10, TimeUnit.SECONDS);
            assertThat(right.get(10, TimeUnit.SECONDS)).isNotEqualTo(firstWon);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE stock_id=? AND action='RESERVE'",
                Integer.class, stock)).isEqualTo(1);
            send("manager", "/plans/" + (firstWon ? first : second) + "/cancel", Map.of("reason", "Release for another order"))
                .andExpect(status().isOk());
        }
        assertThat(jdbc.queryForObject("SELECT status FROM stock_units WHERE id=?", String.class, stock)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForList("SELECT action FROM stock_movements WHERE stock_id=? ORDER BY id", String.class, stock))
            .containsExactly("RECEIPT", "RESERVE", "RELEASE");
    }

    @Test
    void aFailedStockMovementRollsBackTheOrderPlanAndReservation() throws Exception {
        long order = order("ROLLBACK", 4000, 1);
        long stock = field(send("inventory", "/stock", receipt("ROLLBACK", 1)), "firstStockId");
        long plan = plan(List.of(order));
        long version = version();
        jdbc.execute("ALTER TABLE stock_movements ADD CONSTRAINT journey_test_rollback CHECK (action <> 'RESERVE' OR stock_id <> " + stock + ")");
        try {
            assertThatThrownBy(() -> inventory.approve("manager", plan)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE stock_movements DROP CONSTRAINT journey_test_rollback");
        }
        assertThat(jdbc.queryForObject("SELECT status FROM stock_units WHERE id=?", String.class, stock)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT status FROM factory_plans WHERE id=?", String.class, plan)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT status FROM factory_orders WHERE id=?", String.class, order)).isEqualTo("APPROVED");
        assertThat(version()).isEqualTo(version);
    }

    @Test
    void scenarioUsesSameDemandWithoutChangingVersionStockOrPlan() throws Exception {
        long order = order("SCENARIO", 3500, 1);
        long stock = field(send("inventory", "/stock", receipt("SCENARIO", 2)), "firstStockId");
        long plan = plan(List.of(order));
        long version = version();
        send("executive", "/scenario", Map.of("currentPlanId", plan, "excludedStockId", stock,
            "proposal", Map.of("orderIds", List.of(order), "kerfMm", 3, "strategy", "BEST_FIT")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.proposed.bars[0].stockId").value(stock + 1));
        assertThat(version()).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT status FROM factory_plans WHERE id=?", String.class, plan)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT status FROM stock_units WHERE id=?", String.class, stock)).isEqualTo("AVAILABLE");
    }

    @Test
    void accountProvisioningBindsTheDepartmentAndRequiresFactoryAuthority() throws Exception {
        var account = Map.of("username", "sales-test-supervisor", "employeeId", 11,
            "role", "SUPERVISOR", "password", "fictional-supply-test");
        workforce("supervisor", "/accounts", account).andExpect(status().isForbidden());
        workforce("manager", "/accounts", account).andExpect(status().isCreated());
        var login = httpBasic("sales-test-supervisor", "fictional-supply-test");
        mvc.perform(get("/api/v1/session").with(login)).andExpect(status().isOk())
            .andExpect(jsonPath("$.department").value("Sales")).andExpect(jsonPath("$.canPlan").value(false));
        mvc.perform(get("/api/v1/assignments/options").with(login)).andExpect(status().isForbidden());
        send("worker", "/orders", Map.of("customer", "Unauthorized", "material", "AL-30", "lengthMm", 1200, "quantity", 2))
            .andExpect(status().isForbidden());
    }

    private boolean raceApprove(long id, CountDownLatch gate) throws Exception {
        gate.await();
        int code = send("manager", "/plans/" + id + "/approve", Map.of()).andReturn().getResponse().getStatus();
        assertThat(code).isIn(200, 409);
        return code == 200;
    }

    private long order(String material, int length, int quantity) throws Exception {
        long id = field(send("sales", "/orders", Map.of("customer", "Fictional " + material, "material", material,
            "lengthMm", length, "quantity", quantity)).andExpect(status().isCreated()), "id");
        send("sales", "/orders/" + id + "/quote", Map.of("sellingPrice", 2500, "estimatedCost", 1200))
            .andExpect(status().isNoContent());
        send("manager", "/orders/" + id + "/approve", Map.of()).andExpect(status().isNoContent());
        return id;
    }

    private long plan(List<Long> orders) throws Exception {
        return json.readTree(send("manager", "/plans", Map.of("orderIds", orders, "kerfMm", 3, "strategy", "FIRST_FIT"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("plan").path("id").asLong();
    }

    private Map<String, Object> schedule(String start, String end) {
        return Map.of("employeeId", 1, "machineId", 1, "start", "2027-01-12T" + start,
            "end", "2027-01-12T" + end);
    }

    private Map<String, Object> receipt(String material, int units) {
        return Map.of("material", material, "origin", "TEST-" + material, "lengthMm", 6000, "units", units, "unitCost", 600, "receiptReference", "RECEIPT-" + material);
    }

    private long field(ResultActions response, String field) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsString()).get(field).asLong();
    }

    private long version() {
        return jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
    }

    private ResultActions send(String actor, String path, Object body) throws Exception {
        return call("/api/v1/factory" + path, actor, body);
    }

    private ResultActions workforce(String actor, String path, Object body) throws Exception {
        return call("/api/v1/workforce" + path, actor, body);
    }

    private ResultActions call(String route, String actor, Object body) throws Exception {
        return mvc.perform(post(route).with(httpBasic(actor, PASSWORD)).with(csrf()).contentType("application/json")
            .content(json.writeValueAsBytes(body)));
    }
    private void setTimeToSlotStart(long job) {
        long start = jdbc.queryForObject("SELECT start_epoch FROM assignments WHERE id=?", Long.class, job);
        org.mockito.Mockito.doReturn(Instant.ofEpochSecond(start)).when(time).nowInstant();
    }

}
