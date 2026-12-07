package com.forgeflow.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SpecialistPermissionTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test void financeResponsibilitiesAreAuditedAndDepartmentScoped() throws Exception {
        String grants = "{\"responsibilities\":[\"FINANCE_CLERK\",\"FINANCE_MANAGER\"]}";
        mvc.perform(put("/api/v1/workforce/accounts/inventory/responsibilities")
                .with(httpBasic("manager", "forgeflow-demo")).with(csrf()).contentType("application/json").content(grants))
            .andExpect(status().isBadRequest());
        jdbc.update("UPDATE employees SET department='Finance' WHERE id=12");
        mvc.perform(put("/api/v1/workforce/accounts/inventory/responsibilities")
                .with(httpBasic("manager", "forgeflow-demo")).with(csrf()).contentType("application/json").content(grants))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/session").with(httpBasic("inventory", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.canRecordFinance").value(true))
            .andExpect(jsonPath("$.canReverseFinance").value(true)).andExpect(jsonPath("$.canInspect").value(false));
        jdbc.update("UPDATE employees SET department='Inventory' WHERE id=12");
        mvc.perform(get("/api/v1/session").with(httpBasic("inventory", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.canRecordFinance").value(false));
    }
}
