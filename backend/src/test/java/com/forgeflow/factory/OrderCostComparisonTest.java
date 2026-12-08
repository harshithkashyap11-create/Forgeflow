package com.forgeflow.factory;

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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class OrderCostComparisonTest {
    private static final long ORDER = 911;
    private static final String API = "/api/v1/factory";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test void comparesLikeQuantitiesAndRestatesOpenPeriodsAfterLateExpensesAndReversal() throws Exception {
        createFixture();
        comparison().andExpect(jsonPath("$.fullOrder.orderedUnits").value(3))
            .andExpect(jsonPath("$.fullOrder.estimatedDirectCost").value(165))
            .andExpect(jsonPath("$.components[0].recorded").value(90.01))
            .andExpect(jsonPath("$.components[1].recorded").value(60))
            .andExpect(jsonPath("$.components[2].recorded").value(0))
            .andExpect(jsonPath("$.components[3].state").value("PENDING"))
            .andExpect(jsonPath("$.fullOrder.variance").isEmpty());
        period("2026-11-06").andExpect(jsonPath("$.asOf").isNotEmpty())
            .andExpect(jsonPath("$.unresolvedCostOrders").value(1));
        var expense = send("/orders/" + ORDER + "/financial-records", Map.of("kind","EXPENSE","amount","16.00",
            "date","2026-12-08","reference","LATE-COST-911")).andExpect(status().isCreated()).andReturn();
        long expenseId = json.readTree(expense.getResponse().getContentAsString()).get("id").asLong();
        comparison().andExpect(jsonPath("$.fullOrder.recordedDirectCost").value(166.01))
            .andExpect(jsonPath("$.fullOrder.variance").value(1.01))
            .andExpect(jsonPath("$.delivered.units").value(2))
            .andExpect(jsonPath("$.delivered.estimatedDirectCost").value(110))
            .andExpect(jsonPath("$.delivered.recordedDirectCost").value(110.67))
            .andExpect(jsonPath("$.sources.expenses[0].id").value(expenseId));
        period("2026-11-06").andExpect(jsonPath("$.orders[0].appliedCost").value(55.34));
        period("2026-12-06").andExpect(jsonPath("$.orders[0].appliedCost").value(55.33));
        send("/orders/" + ORDER + "/financial-records/" + expenseId + "/reverse", Map.of("reason","Invoice duplicate"))
            .andExpect(status().isCreated());
        period("2026-11-06").andExpect(jsonPath("$.orders[0].appliedCost").value(50));
        period("2026-12-06").andExpect(jsonPath("$.orders[0].appliedCost").value(50.01));
        comparison().andExpect(jsonPath("$.components[3].recorded").value(0))
            .andExpect(jsonPath("$.sources.expenses[1].reversedId").value(expenseId));
    }

    private ResultActions comparison() throws Exception {
        return mvc.perform(get(API + "/orders/" + ORDER + "/cost-comparison").with(httpBasic("executive","forgeflow-demo")))
            .andExpect(status().isOk());
    }

    private ResultActions period(String date) throws Exception {
        return mvc.perform(get(API + "/executive").param("from",date).param("to",date)
            .with(httpBasic("executive","forgeflow-demo"))).andExpect(status().isOk());
    }

    private ResultActions send(String path, Object data) throws Exception {
        return mvc.perform(post(API + path).with(httpBasic("manager","forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(data)));
    }

    private void createFixture() {
        jdbc.update("INSERT INTO products (code) VALUES ('COST-FRAME')");
        jdbc.update("INSERT INTO product_revisions VALUES (911,'COST-FRAME',1,'Cost fixture frame',1,'fixture')");
        jdbc.update("INSERT INTO product_components VALUES (911,'PART',1,'MAT','GRADE','PROFILE',900,1,100)");
        jdbc.update("INSERT INTO product_operations VALUES (911,'CUT',1,'CUTTING',20)");
        jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status,selling_price,quoted_cost)
            VALUES (911,'Fictional cost customer','MAT',900,3,'PRODUCED',360,165)
            """);
        jdbc.update("INSERT INTO product_order_specs VALUES (911,911,DATE '2026-12-06')");
        jdbc.update("""
            INSERT INTO product_quotations (order_id,quote_version,status,valid_until,price,material_cost,labour_cost,
                machine_cost,other_cost,planning_version,created_epoch,actor)
            VALUES (911,1,'CONFIRMED',DATE '2026-11-01',360,90,60,0,15,0,1,'fixture')
            """);
        jdbc.update("""
            INSERT INTO order_selection_reviews (id,planning_version,algorithm,proposed_by,proposed_epoch,result_json)
            VALUES (911,0,'TEST','fixture',1,'{}')
            """);
        jdbc.update("INSERT INTO routed_batches (id,kerf_mm,material_status) VALUES (911,3,'CONSUMED')");
        jdbc.update("INSERT INTO routed_batch_orders VALUES (911,911,90.01)");
        jdbc.update("INSERT INTO routed_jobs (work_order,batch_id,order_id,operation_code) VALUES ('CUT-1048',911,911,'CUT')");
        jdbc.update("""
            INSERT INTO assignments (id,work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by,start_epoch,end_epoch)
            VALUES (911,'CUT-1048',1,1,TIMESTAMP '2026-11-06 09:00:00',TIMESTAMP '2026-11-06 10:00:00','COMPLETED','fixture',1,3601)
            """);
        jdbc.update("INSERT INTO production_runs (assignment_id,active_seconds) VALUES (911,360)");
        jdbc.update("""
            INSERT INTO shipments (id,order_id,reference,quantity,status,reserved_at,shipped_at,delivered_date)
            VALUES (911,911,'COST-SHIP',2,'DELIVERED',TIMESTAMP '2026-11-06 08:00:00',
                TIMESTAMP '2026-11-06 09:00:00',DATE '2026-11-06')
            """);
        jdbc.update("INSERT INTO invoices (id,order_id,reference,status,currency,issued_date,actor) VALUES (911,911,'COST-ONE','ISSUED','INR',DATE '2026-11-06','fixture')");
        jdbc.update("INSERT INTO invoices (id,order_id,reference,status,currency,issued_date,actor) VALUES (912,911,'COST-TWO','ISSUED','INR',DATE '2026-12-06','fixture')");
        jdbc.update("INSERT INTO invoice_lines VALUES (911,1,120)");
        jdbc.update("INSERT INTO invoice_lines VALUES (912,1,120)");
    }
}
