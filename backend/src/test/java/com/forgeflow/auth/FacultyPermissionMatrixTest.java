package com.forgeflow.auth;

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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class FacultyPermissionMatrixTest {
    private static final String PASSWORD = "forgeflow-demo";
    private static final String API = "/api/v1/factory";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test void procurementInventoryAndFactoryManagementHaveSeparateWritePermissions() throws Exception {
        specialist("buyer", 51, "Procurement", "PROCUREMENT_CLERK");
        var supplier = Map.of("name", "Permission fixture supplier", "contact", "Fictional buyer", "details", "buyer@example.invalid");
        var stock = Map.of("material", "PERM", "origin", "PERM-LOT", "lengthMm", 6000,
            "units", 1, "unitCost", "600.00", "receiptReference", "PERM-STOCK");
        var criterion = Map.of("label", "Permission fixture", "instruction", "Verify the dimension.");
        var before = snapshot();
        send("inventory", "/suppliers", supplier).andExpect(status().isForbidden());
        send("buyer", "/stock", stock).andExpect(status().isForbidden());
        send("supervisor", "/inspection-criteria", criterion).andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(before);
        send("buyer", "/suppliers", supplier).andExpect(status().isCreated());
        send("inventory", "/stock", stock).andExpect(status().isCreated());
        send("manager", "/inspection-criteria", criterion).andExpect(status().isCreated());
        read("sales", "/procurement").andExpect(status().isForbidden());
        read("buyer", "/procurement").andExpect(status().isOk());
        read("inventory", "/procurement").andExpect(status().isOk());
    }

    @Test void qualityDispatchFinanceAndExecutiveFollowRecordBoundaries() throws Exception {
        specialist("inspector", 52, "Quality", "QUALITY_INSPECTOR");
        specialist("clerk", 53, "Finance", "FINANCE_CLERK");
        long order = createProducedOrder(61);
        long other = createProducedOrder(62);
        long criterion = id(send("manager", "/inspection-criteria", Map.of("label", "Matrix dimensions", "instruction", "Measure the part.")));
        var inspection = Map.of("criteriaId", criterion, "kind", "INITIAL", "accepted", 1,
            "rejected", 0, "rework", 0, "notes", "Dimension within tolerance");
        var shipment = Map.of("reference", "MATRIX-SHIP", "quantity", 1);
        var expense = Map.of("kind", "EXPENSE", "amount", "10.00", "date", "2026-12-08", "reference", "MATRIX-EXPENSE");
        String path = "/orders/" + order;
        var before = snapshot();
        send("dispatch", path + "/quality", inspection).andExpect(status().isForbidden());
        send("inspector", path + "/shipments", shipment).andExpect(status().isForbidden());
        send("executive", path + "/financial-records", expense).andExpect(status().isForbidden());
        read("worker", path + "/cost").andExpect(status().isForbidden());
        read("inspector", path + "/financial-records").andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(before);

        send("inspector", path + "/quality", inspection).andExpect(status().isOk());
        var fulfilment = json.readTree(send("dispatch", path + "/shipments", shipment).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString());
        long reservation = fulfilment.path("shipments").get(0).path("id").asLong();
        long financialRecord = id(send("clerk", path + "/financial-records", expense).andExpect(status().isCreated()));
        var afterAllowed = snapshot();
        send("dispatch", "/orders/" + other + "/shipments/" + reservation + "/ship", Map.of()).andExpect(status().isNotFound());
        send("clerk", path + "/financial-records/" + financialRecord + "/reverse", Map.of("reason", "Correction"))
            .andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(afterAllowed);
        assertThat(jdbc.queryForObject("SELECT status FROM shipments WHERE id=?", String.class, reservation)).isEqualTo("RESERVED");
        read("clerk", path + "/financial-records").andExpect(status().isOk());
        read("executive", "/executive?from=2026-12-08&to=2026-12-08").andExpect(status().isOk());
    }

    @Test void ownerAndDepartmentBoundariesAndSelfGrantDenialsLeaveNoChanges() throws Exception {
        long job = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1042'", Long.class);
        read("worker", "/jobs/" + job + "/instructions").andExpect(status().isOk());
        read("supervisor", "/jobs/" + job + "/instructions").andExpect(status().isOk());
        var before = snapshot();
        var grants = json.writeValueAsBytes(Map.of("responsibilities", List.of("SALES_MANAGER")));
        mvc.perform(put("/api/v1/workforce/accounts/sales/responsibilities").with(httpBasic("sales", PASSWORD))
            .with(csrf()).contentType("application/json").content(grants)).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/workforce/accounts/manager/responsibilities").with(httpBasic("manager", PASSWORD))
            .with(csrf()).contentType("application/json").content(grants)).andExpect(status().isBadRequest());
        read("sales", "/jobs/" + job + "/instructions").andExpect(status().isForbidden());
        send("sales", "/jobs/" + job + "/transition/start", Map.of()).andExpect(status().isForbidden());
        send("supervisor", "/disruptions", Map.of("kind", "EMPLOYEE", "resourceId", 11, "reason", "Out of scope",
            "resolved", false)).andExpect(status().isConflict());
        assertThat(snapshot()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE id=?", String.class, job)).isEqualTo("ASSIGNED");
    }

    private void specialist(String username, long employee, String department, String responsibility) throws Exception {
        jdbc.update("INSERT INTO employees (id,name,department,skill,shift_start,shift_end) VALUES (?,?,?,?,?,?)",
            employee, username, department, "CUTTING", "09:00", "18:00");
        jdbc.update("""
            INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled)
            SELECT ?,?,password_hash,'WORKER',1 FROM employee_accounts WHERE username='worker'
            """, username, employee);
        mvc.perform(put("/api/v1/workforce/accounts/" + username + "/responsibilities").with(httpBasic("manager", PASSWORD))
            .with(csrf()).contentType("application/json").content(json.writeValueAsBytes(Map.of("responsibilities", List.of(responsibility)))))
            .andExpect(status().isNoContent());
    }

    private long createProducedOrder(long id) {
        jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status,selling_price,quoted_cost)
            VALUES (?,'Matrix customer','PERM',500,1,'PRODUCED',100,50)
            """, id);
        return id;
    }

    private ResultActions read(String user, String path) throws Exception {
        return mvc.perform(get(API + path).with(httpBasic(user, PASSWORD)));
    }

    private ResultActions send(String user, String path, Object payload) throws Exception {
        return mvc.perform(post(API + path).with(httpBasic(user, PASSWORD)).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(payload)));
    }

    private long id(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("id").asLong();
    }

    private List<Long> snapshot() {
        var counts = new java.util.ArrayList<Long>();
        for (String table : List.of("factory_audit", "assignment_audit", "workforce_audit", "account_responsibilities",
            "notifications", "assignments", "production_runs", "resource_disruptions", "suppliers", "stock_units",
            "stock_movements", "inspection_criteria", "quality_inspections", "shipments", "order_financial_records")) {
            counts.add(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        }
        counts.add(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class));
        counts.add(jdbc.queryForObject("SELECT SUM(session_generation) FROM employee_accounts", Long.class));
        return counts;
    }
}
