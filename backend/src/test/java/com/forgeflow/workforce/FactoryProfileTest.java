package com.forgeflow.workforce;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class FactoryProfileTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void setupRequiresManagerAndRetainsThePreviousRevision() throws Exception {
        var changes = Map.of("name", "Apex Aluminium", "address", "10 Test Lane", "currency", "INR", "status", "ACTIVE");
        mvc.perform(put("/api/v1/workforce/profile").with(httpBasic("worker", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content(json.writeValueAsBytes(changes)))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/workforce/profile").with(httpBasic("manager", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.missing[0]").value("Factory profile"));
        save(changes);
        save(Map.of("name", "Apex Aluminium Works", "address", "10 Test Lane", "currency", "INR", "status", "ACTIVE"));
        mvc.perform(get("/api/v1/workforce/profile").with(httpBasic("manager", "forgeflow-demo")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.current.name").value("Apex Aluminium Works"))
            .andExpect(jsonPath("$.history[1].name").value("Apex Aluminium"));
    }

    @Test void configuredHoldBlocksNewEnquiriesAndLeavesExistingAssignmentsReadable() throws Exception {
        save(Map.of("name", "Apex Aluminium", "address", "10 Test Lane", "currency", "INR", "status", "ON_HOLD"));
        mvc.perform(post("/api/v1/factory/orders").with(httpBasic("sales", "forgeflow-demo")).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("customer", "Fictional", "material", "AL-30", "lengthMm", 500, "quantity", 1))))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/assignments").with(httpBasic("manager", "forgeflow-demo"))).andExpect(status().isOk());
    }

    private void save(Map<String, String> changes) throws Exception {
        mvc.perform(put("/api/v1/workforce/profile").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content(json.writeValueAsBytes(changes)))
            .andExpect(status().isOk());
    }
}
