package com.forgeflow.workforce;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class FactoryCalendarTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc;
    @Test void calendarChangesRequireManagerAndCannotInvalidateExistingCommitments() throws Exception {
        String body="{\"shiftStart\":\"09:00\",\"shiftEnd\":\"18:00\",\"start\":\"10:30\",\"end\":\"11:00\"}";
        mvc.perform(post("/api/v1/workforce/calendar/breaks").with(httpBasic("supervisor","forgeflow-demo")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/workforce/calendar/breaks").with(httpBasic("manager","forgeflow-demo")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_shift_breaks",Integer.class)).isZero();
        mvc.perform(post("/api/v1/workforce/calendar/holidays").with(httpBasic("manager","forgeflow-demo")).with(csrf()).contentType("application/json").content("{\"date\":\"2027-01-12\",\"description\":\"Holiday\"}")).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_holidays",Integer.class)).isZero();
    }
}
