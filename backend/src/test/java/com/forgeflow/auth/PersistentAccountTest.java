package com.forgeflow.auth;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PersistentAccountTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired BCryptPasswordEncoder passwords;

  @Test void storedAccountAuthenticatesAndDisabledAccountDoesNot() throws Exception {
    jdbc.update("INSERT INTO employee_accounts (username, employee_id, password_hash, role, enabled) VALUES (?, ?, ?, ?, ?)",
        "teststored", 1, passwords.encode("long-fictional-password"), "WORKER", 1);
    try {
      mvc.perform(get("/api/v1/session").with(httpBasic("teststored", "long-fictional-password")))
          .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("WORKER"));
      jdbc.update("UPDATE employee_accounts SET enabled = 0 WHERE username = ?", "teststored");
      mvc.perform(get("/api/v1/session").with(httpBasic("teststored", "long-fictional-password")))
          .andExpect(status().isUnauthorized());
    } finally { jdbc.update("DELETE FROM employee_accounts WHERE username = ?", "teststored"); }
  }
}
