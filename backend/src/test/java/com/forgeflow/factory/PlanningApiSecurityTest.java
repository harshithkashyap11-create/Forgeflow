package com.forgeflow.factory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlanningApiSecurityTest {
    @Autowired MockMvc mvc;
    static final String SCHEDULE="{\"start\":\"2027-01-12T09:00:00\",\"end\":\"2027-01-12T18:00:00\",\"durationSeconds\":3600}";
    static final String REPAIR="{\"kind\":\"EMPLOYEE\",\"resourceId\":1,\"start\":\"2027-01-12T09:00:00\",\"end\":\"2027-01-12T18:00:00\",\"reason\":\"absence\"}";
    @Test void mutationEndpointsRequireCsrfAndAuthorizedDepartment() throws Exception {
        mvc.perform(post("/api/v1/factory/schedules/preview").with(httpBasic("manager","forgeflow-demo"))
            .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/factory/schedules/preview").with(httpBasic("sales","forgeflow-demo")).with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/factory/repairs/preview").with(httpBasic("worker","forgeflow-demo")).with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON).content(REPAIR)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/factory/scheduling-scenario").with(httpBasic("executive","forgeflow-demo")).with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON).content(REPAIR)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/factory/repairs/missing/publish").with(httpBasic("worker","forgeflow-demo")).with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    }
}
