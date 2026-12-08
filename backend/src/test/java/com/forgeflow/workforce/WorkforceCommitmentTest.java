package com.forgeflow.workforce;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WorkforceCommitmentTest {
  @Autowired MockMvc mvc;

  @Test void rejectsEmployeeSkillChangeThatBreaksConfirmedWork() throws Exception {
    mvc.perform(put("/api/v1/workforce/employees/1").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
        .contentType("application/json")
        .content("""
          {"name":"Ravi","department":"Cutting","skill":"ASSEMBLY","shiftStart":"09:00","shiftEnd":"18:00"}
          """))
      .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("CUT-1042")));
  }

  @Test void rejectsMachineDeactivationThatBreaksConfirmedWork() throws Exception {
    mvc.perform(put("/api/v1/workforce/machines/1").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
        .contentType("application/json")
        .content("""
          {"name":"Cutting saw 1","skill":"CUTTING","active":false}
          """))
      .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("CUT-1042")));
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void protectsTheCapabilityUsedByAConfirmedAssignment() throws Exception {
    mvc.perform(post("/api/v1/workforce/catalog/skills").with(httpBasic("manager","forgeflow-demo")).with(csrf())
        .contentType("application/json").content("{\"name\":\"TEST-FORMING\"}"))
      .andExpect(status().isCreated());
    mvc.perform(put("/api/v1/workforce/machines/1").with(httpBasic("manager","forgeflow-demo")).with(csrf())
        .contentType("application/json").content("""
          {"name":"Cutting saw 1","skill":"TEST-FORMING","active":true,"additionalSkills":["CUTTING"]}
          """))
      .andExpect(status().isOk());
    mvc.perform(get("/api/v1/assignments/options").with(httpBasic("manager","forgeflow-demo")))
      .andExpect(status().isOk()).andExpect(jsonPath("$.machines[?(@.id==1)]").isNotEmpty());
    mvc.perform(put("/api/v1/workforce/machines/1").with(httpBasic("manager","forgeflow-demo")).with(csrf())
        .contentType("application/json").content("""
          {"name":"Cutting saw 1","skill":"TEST-FORMING","active":true,"additionalSkills":[]}
          """))
      .andExpect(status().isConflict());
  }

  @Test void rejectsShiftChangeThatExcludesConfirmedWork() throws Exception {
    mvc.perform(put("/api/v1/workforce/employees/1").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
        .contentType("application/json")
        .content("""
          {"name":"Ravi","department":"Cutting","skill":"CUTTING","shiftStart":"11:00","shiftEnd":"18:00"}
          """))
      .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("CUT-1042")));
  }

  @Test void workerCannotEditFactoryResources() throws Exception {
    mvc.perform(put("/api/v1/workforce/machines/1").with(httpBasic("worker", "forgeflow-demo")).with(csrf())
        .contentType("application/json")
        .content("""
          {"name":"Saw","skill":"CUTTING","active":true}
          """))
      .andExpect(status().isForbidden());
  }
}
