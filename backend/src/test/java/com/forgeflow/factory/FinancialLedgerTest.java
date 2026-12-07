package com.forgeflow.factory;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class FinancialLedgerTest {
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired OrdersService orders;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private org.springframework.test.web.servlet.ResultActions postAs(String who, String path, Object body) throws Exception {
        return mvc.perform(post("/api/v1/factory" + path).with(httpBasic(who,"forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(body)));
    }
    @Test void recordsPaymentsAndExpensesOnceAndReversesWithTraceability() throws Exception {
        var response = postAs("sales", "/orders", Map.of("customer","Ledger test", "material","LEDGER", "lengthMm",100,"quantity",1)).andReturn();
        long order = json.readTree(response.getResponse().getContentAsString()).get("id").asLong();
        postAs("sales", "/orders/"+order+"/quote", Map.of("sellingPrice",1000,"estimatedCost",400)).andExpect(status().isNoContent());
        var payment = Map.of("kind","PAYMENT","amount","250.25","date","2027-01-12","reference","PAY-1");
        postAs("sales", "/orders/"+order+"/financial-records", payment).andExpect(status().isForbidden());
        var saved = postAs("manager", "/orders/"+order+"/financial-records", payment).andExpect(status().isCreated()).andReturn();
        long record = json.readTree(saved.getResponse().getContentAsString()).get("id").asLong();
        postAs("manager", "/orders/"+order+"/financial-records", payment).andExpect(status().isConflict());
        postAs("manager", "/orders/"+order+"/financial-records", Map.of("kind","EXPENSE","amount","15.50","date","2027-01-12","reference","EXP-1")).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/factory/orders/"+order+"/cost").with(httpBasic("executive","forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.paymentsReceived").value(250.25)).andExpect(jsonPath("$.recordedExpenses").value(15.50));
        postAs("manager", "/orders/"+order+"/financial-records/"+record+"/reverse", Map.of("reason","Incorrect receipt"))
            .andExpect(status().isCreated());
        postAs("manager", "/orders/"+order+"/financial-records/"+record+"/reverse", Map.of("reason","Duplicate reversal"))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/factory/orders/"+order+"/cost").with(httpBasic("executive","forgeflow-demo")))
            .andExpect(jsonPath("$.paymentsReceived").value(0));
    }
    @Test void failedAuditRollsBackFinancialEntry() throws Exception {
        var response = postAs("sales", "/orders", Map.of("customer","Rollback", "material","ROLLFIN", "lengthMm",100,"quantity",1)).andReturn();
        long order = json.readTree(response.getResponse().getContentAsString()).get("id").asLong();
        postAs("sales", "/orders/"+order+"/quote", Map.of("sellingPrice",1000,"estimatedCost",400)).andExpect(status().isNoContent());
        long version = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
        jdbc.execute("ALTER TABLE factory_audit ADD CONSTRAINT test_financial_audit CHECK (action <> 'FINANCIAL_RECORDED' OR subject <> 'Order " + order + "')");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> orders.financialRecord("manager", order,
                new FactoryRecords.FinancialInput("PAYMENT", new java.math.BigDecimal("10.00"), java.time.LocalDate.of(2027,1,12), "ROLLBACK-FIN")))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally { jdbc.execute("ALTER TABLE factory_audit DROP CONSTRAINT test_financial_audit"); }
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_financial_records WHERE order_id=?", Integer.class, order)).isZero();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class)).isEqualTo(version);
    }

}
