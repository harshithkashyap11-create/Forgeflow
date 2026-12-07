package com.forgeflow.assignments;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AssignmentIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AssignmentService service;
  @Autowired JdbcTemplate jdbc;

  @Test
  void listingExposesSeededAssignmentAndAvailableOptions() throws Exception {
    mvc.perform(get("/api/v1/assignments").with(httpBasic("manager", "forgeflow-demo")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].workOrder").value("CUT-1042"))
        .andExpect(jsonPath("$[0].machineId").value(1));
    mvc.perform(get("/api/v1/assignments/options").with(httpBasic("manager", "forgeflow-demo")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.employees[0].name").value("Ravi"))
        .andExpect(jsonPath("$.workOrders[0].code").value("CUT-1048"));
  }

  @Test
  void overlapIsRejectedAndBoundaryIsAvailable() throws Exception {
    var overlap =
        Map.of(
            "workOrder",
            "CUT-1048",
            "employeeId",
            1,
            "machineId",
            1,
            "scheduledStart",
            "2027-01-12T11:00:00",
            "scheduledEnd",
            "2027-01-12T13:00:00");
    mvc.perform(
            post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(overlap)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.conflicts[0]").exists())
        .andExpect(jsonPath("$.suggestedStart").value("2027-01-12T12:00:00"));
    var boundary =
        Map.of(
            "workOrder",
            "CUT-1048",
            "employeeId",
            1,
            "machineId",
            1,
            "scheduledStart",
            "2027-01-12T12:00:00",
            "scheduledEnd",
            "2027-01-12T14:00:00");
    mvc.perform(
            post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(boundary)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.available").value(true));
  }

  @Test
  void simultaneousConflictsCommitOnlyOnce() throws Exception {
    long version =
        jdbc.queryForObject(
            "select planning_version from factory_planning_state where factory_id=1", Long.class);
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Boolean> a = () -> create(start, "CUT-1050");
      Callable<Boolean> b = () -> create(start, "CUT-1051");
      var first = pool.submit(a);
      var second = pool.submit(b);
      start.countDown();
      assertThat(
              (first.get(10, TimeUnit.SECONDS) ? 1 : 0)
                  + (second.get(10, TimeUnit.SECONDS) ? 1 : 0))
          .isEqualTo(1);
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from assignments where work_order in ('CUT-1050','CUT-1051')",
                  Integer.class))
          .isEqualTo(1);
      assertThat(
              jdbc.queryForObject(
                  "select planning_version from factory_planning_state where factory_id=1",
                  Long.class))
          .isEqualTo(version + 1);
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from assignment_audit where work_order in"
                      + " ('CUT-1050','CUT-1051')",
                  Integer.class))
          .isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void failedAuditRollsBackAssignmentAndVersion() {
    long version =
        jdbc.queryForObject(
            "select planning_version from factory_planning_state where factory_id=1", Long.class);
    var request =
        new AssignmentRequest(
            "CUT-1049",
            2L,
            2L,
            java.time.LocalDateTime.parse("2027-01-12T13:00:00"),
            java.time.LocalDateTime.parse("2027-01-12T14:00:00"));
    jdbc.execute(
        "alter table assignment_audit add constraint test_reject_audit check (work_order <>"
            + " 'CUT-1049')");
    try {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(request, "test"))
          .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    } finally {
      jdbc.execute("alter table assignment_audit drop constraint test_reject_audit");
    }
    assertThat(
            jdbc.queryForObject(
                "select count(*) from assignments where work_order='CUT-1049'", Integer.class))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "select planning_version from factory_planning_state where factory_id=1",
                Long.class))
        .isEqualTo(version);
  }

  @Test
  void machineConflictBlocksAnotherEmployee() throws Exception {
    var busyMachine =
        Map.of(
            "workOrder",
            "CUT-1048",
            "employeeId",
            2,
            "machineId",
            1,
            "scheduledStart",
            "2027-01-12T11:00:00",
            "scheduledEnd",
            "2027-01-12T12:00:00");
    mvc.perform(
            post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(busyMachine)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.conflicts[0].workOrder").value("CUT-1042"));
  }

  @Test
  void planningAccountsCannotAssignOutsideCuttingDepartment() throws Exception {
    jdbc.update(
        "INSERT INTO employees VALUES (99, 'Other', 'Assembly', 'CUTTING', '09:00', '18:00')");
    try {
      var request =
          Map.of(
              "workOrder",
              "CUT-1048",
              "employeeId",
              99,
              "machineId",
              1,
              "scheduledStart",
              "2027-01-12T12:00:00",
              "scheduledEnd",
              "2027-01-12T13:00:00");
      mvc.perform(
              post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(json.writeValueAsBytes(request)))
          .andExpect(status().isBadRequest());
    } finally {
      jdbc.update("DELETE FROM employees WHERE id = 99");
    }
  }

  @Test
  void shiftViolationIsRejected() throws Exception {
    var outside =
        Map.of(
            "workOrder",
            "CUT-1048",
            "employeeId",
            1,
            "machineId",
            1,
            "scheduledStart",
            "2027-01-12T17:00:00",
            "scheduledEnd",
            "2027-01-12T19:00:00");
    mvc.perform(
            post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(outside)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ASSIGNMENT_CONSTRAINT"));
  }

  @Test
  void rejectsFractionalSecondsAndDatesOutsideOracleRange() throws Exception {
    for (String[] dates :
        new String[][] {
          {"2027-01-12T12:00:00.000000001", "2027-01-12T13:00:00"},
          {"0000-01-12T12:00:00", "0000-01-12T13:00:00"},
          {"+10000-01-12T12:00:00", "+10000-01-12T13:00:00"}
        }) {
      var request =
          Map.of(
              "workOrder",
              "CUT-1048",
              "employeeId",
              1,
              "machineId",
              1,
              "scheduledStart",
              dates[0],
              "scheduledEnd",
              dates[1]);
      mvc.perform(
              post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(json.writeValueAsBytes(request)))
          .andExpect(status().isBadRequest());
    }
  }

  @Test
  void hidesOtherDepartmentsBookingWhileAvoidingItsMachineTime() throws Exception {
    jdbc.update(
        "INSERT INTO employees VALUES (99, 'Other', 'Assembly', 'CUTTING', '09:00', '18:00')");
    jdbc.update("INSERT INTO work_orders VALUES ('SECRET-1', 'Private job', 'CUTTING', 1)");
    jdbc.update(
        "INSERT INTO assignments (work_order, employee_id, machine_id, scheduled_start,"
            + " scheduled_end, status, created_by) VALUES ('SECRET-1', 99, 2, TIMESTAMP '2027-01-13"
            + " 10:00:00', TIMESTAMP '2027-01-13 12:00:00', 'ASSIGNED', 'other')");
    jdbc.update("UPDATE assignments SET start_epoch=?,end_epoch=? WHERE work_order='SECRET-1'",
        java.time.Instant.parse("2027-01-13T04:30:00Z").getEpochSecond(),java.time.Instant.parse("2027-01-13T06:30:00Z").getEpochSecond());
    try {
      var request =
          Map.of(
              "workOrder",
              "CUT-1048",
              "employeeId",
              1,
              "machineId",
              2,
              "scheduledStart",
              "2027-01-13T11:00:00",
              "scheduledEnd",
              "2027-01-13T12:00:00");
      String body =
          mvc.perform(
                  post("/api/v1/assignments/check-conflicts").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                      .contentType(MediaType.APPLICATION_JSON)
                      .content(json.writeValueAsBytes(request)))
              .andExpect(status().isConflict())
              .andExpect(jsonPath("$.code").value("ASSIGNMENT_OVERLAP"))
              .andExpect(jsonPath("$.suggestedStart").value("2027-01-13T12:00:00"))
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(body)
          .doesNotContain(
              "SECRET-1", "Private job", "employeeId", "scheduledStart", "scheduledEnd");
    } finally {
      jdbc.update("DELETE FROM assignments WHERE work_order = 'SECRET-1'");
      jdbc.update("DELETE FROM work_orders WHERE code = 'SECRET-1'");
      jdbc.update("DELETE FROM employees WHERE id = 99");
    }
  }

  @Test
  void optionsExcludeResourcesIncompatibleWithCutting() throws Exception {
    jdbc.update("INSERT INTO machines VALUES (99, 'Assembly machine', 'ASSEMBLY', 1)");
    jdbc.update("INSERT INTO work_orders VALUES ('ASSEMBLY-1', 'Assembly order', 'ASSEMBLY', 1)");
    try {
      String body =
          mvc.perform(get("/api/v1/assignments/options").with(httpBasic("manager", "forgeflow-demo")))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(body).doesNotContain("Assembly machine", "ASSEMBLY-1");
    } finally {
      jdbc.update("DELETE FROM work_orders WHERE code = 'ASSEMBLY-1'");
      jdbc.update("DELETE FROM machines WHERE id = 99");
    }
  }

  private boolean create(CountDownLatch start, String order) throws Exception {
    start.await();
    try {
      service.create(
          new AssignmentRequest(
              order,
              1L,
              1L,
              java.time.LocalDateTime.parse("2027-01-12T15:00:00"),
              java.time.LocalDateTime.parse("2027-01-12T16:00:00")),
          "test");
      return true;
    } catch (AssignmentConflictException expected) {
      return false;
    }
  }
}
