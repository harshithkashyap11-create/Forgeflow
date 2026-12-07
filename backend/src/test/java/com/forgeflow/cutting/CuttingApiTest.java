package com.forgeflow.cutting;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CuttingApiTest {
    @Autowired
    MockMvc mvc;

    @Test
    void plansTheCompatibleOrderBatch() throws Exception {
        mvc.perform(post("/api/v1/cutting-plans/generate")
                        .with(httpBasic("manager", "forgeflow-demo"))
                        .with(csrf().asHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"stockLengthMm":6000,"kerfMm":3,"demands":[
                                  {"orderReference":"CUT-1042","lengthMm":3400,"quantity":3},
                                  {"orderReference":"CUT-1048","lengthMm":2500,"quantity":3}
                                ]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.barsUsed").value(3))
                .andExpect(jsonPath("$.bars[0].remainingLengthMm").value(94))
                .andExpect(jsonPath("$.utilizationPercent").value(98.33));
    }

    @Test
    void rejectsDemandThatWouldCreateAnUnboundedPlanningRequest() throws Exception {
        mvc.perform(post("/api/v1/cutting-plans/generate")
                        .with(httpBasic("manager", "forgeflow-demo"))
                        .with(csrf().asHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"stockLengthMm":6000,"kerfMm":3,"demands":[
                                  {"orderReference":"CUT-1042","lengthMm":3400,"quantity":1000000000}
                                ]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CUTTING_INPUT"));
    }
}
