package com.forgeflow.factory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FactoryJourneyTest {
    @Autowired MockMvc mvc;

    @Test
    void acceptsAnEnquiryFromTheFactoryManager() throws Exception {
        mvc.perform(post("/api/v1/factory/orders").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
                .contentType("application/json")
                .content("""
                    {"customer":"Fictional windows","material":"AL-30","lengthMm":1200,"quantity":2}
                    """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").isNumber());
    }

    @Test
    void rejectsEnquiryFromCuttingWorker() throws Exception {
        mvc.perform(post("/api/v1/factory/orders").with(httpBasic("worker", "forgeflow-demo")).with(csrf())
                .contentType("application/json")
                .content("""
                    {"customer":"Fictional windows","material":"AL-30","lengthMm":1200,"quantity":2}
                    """)).andExpect(status().isForbidden());
    }
}
