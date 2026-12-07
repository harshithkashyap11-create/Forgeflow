package com.forgeflow.workforce;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
class EmployeeLeaveTest {
    @Autowired MockMvc mvc;

    @Test void existingAssignmentBlocksLeave() throws Exception {
        mvc.perform(post("/api/v1/workforce/employees/1/leave").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content("{\"date\":\"2027-01-12\",\"reason\":\"Unavailable\"}"))
            .andExpect(status().isConflict());
    }

    @Test void confirmedLeaveBlocksNewAssignmentUntilRevoked() throws Exception {
        mvc.perform(post("/api/v1/workforce/employees/2/leave").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content("{\"date\":\"2027-01-12\",\"reason\":\"Unavailable\"}"))
            .andExpect(status().isCreated());
        String assignment = """
            {"workOrder":"CUT-1048","employeeId":2,"machineId":2,"scheduledStart":"2027-01-12T10:00:00","scheduledEnd":"2027-01-12T11:00:00"}
            """;
        mvc.perform(post("/api/v1/assignments").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content(assignment))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("leave")));
        mvc.perform(delete("/api/v1/workforce/employees/2/leave/2027-01-12").with(httpBasic("manager", "forgeflow-demo")).with(csrf()))
            .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/assignments").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json").content(assignment))
            .andExpect(status().isCreated());
    }
}
