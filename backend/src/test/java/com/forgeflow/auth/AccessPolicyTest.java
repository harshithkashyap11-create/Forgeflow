package com.forgeflow.auth;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "forgeflow.test.csrf-transport=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccessPolicyTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void preservesTheBrowserCsrfCookieAcrossAuthenticatedRequests() throws Exception {
        var login = mvc.perform(get("/api/v1/session").with(httpBasic("manager", "forgeflow-demo")))
                .andExpect(status().isOk()).andReturn().getResponse();
        var csrfCookie = login.getCookie("XSRF-TOKEN");
        var csrfToken = json.readTree(login.getContentAsString()).get("csrfToken").asString();

        mvc.perform(get("/api/v1/assignments/options").with(httpBasic("manager", "forgeflow-demo"))
                        .cookie(csrfCookie))
                .andExpect(status().isOk())
                .andExpect(cookie().doesNotExist("XSRF-TOKEN"));

        mvc.perform(post("/api/v1/cutting-plans/generate").with(httpBasic("manager", "forgeflow-demo"))
                        .cookie(csrfCookie).header("X-CSRF-TOKEN", csrfToken)
                        .contentType("application/json")
                        .content("""
                                {"stockLengthMm":6000,"kerfMm":3,"demands":[
                                  {"orderReference":"CUT-1042","lengthMm":3400,"quantity":1}
                                ]}
                                """))
                .andExpect(status().isOk())
                .andExpect(cookie().doesNotExist("XSRF-TOKEN"));
    }

    @Test
    void requiresCredentialsForTheSession() throws Exception {
        mvc.perform(get("/api/v1/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void returnsServerAssignedRoleAndCsrfToken() throws Exception {
        mvc.perform(get("/api/v1/session").with(httpBasic("manager", "forgeflow-demo")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("manager"))
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.csrfToken").isNotEmpty());
    }

    @Test
    void deniesWorkersAccessToThePlanningWorkspace() throws Exception {
        mvc.perform(get("/api/v1/assignments/options").with(httpBasic("worker", "forgeflow-demo")))
                .andExpect(status().isForbidden());
    }

    @Test
    void requiresACsrfTokenForAPostEvenWithCredentials() throws Exception {
        mvc.perform(post("/api/v1/assignments").with(httpBasic("manager", "forgeflow-demo")))
                .andExpect(status().isForbidden());
    }
}
