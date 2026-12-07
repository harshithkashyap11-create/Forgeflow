package com.forgeflow.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BrowserSessionTest {
    @Autowired MockMvc mvc;
    @Autowired AccountAdministration accounts;

    @Test void browserSessionPersistsAcrossRequestsAndIsInvalidatedAtLogout() throws Exception {
        var session = signIn();
        mvc.perform(get("/api/v1/session").session(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("inventory"));
        mvc.perform(post("/api/v1/session/logout").session(session))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/session/logout").session(session).with(csrf()))
            .andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/session")).andExpect(status().isUnauthorized());
    }

    @Test void reEnablingAnAccountDoesNotRestoreEarlierSessions() throws Exception {
        var session = signIn();
        accounts.setEnabled("manager", "inventory", false);
        accounts.setEnabled("manager", "inventory", true);
        mvc.perform(get("/api/v1/session").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }

    @Test void loginRequiresCsrfAndReturnsGenericFailureForBadCredentials() throws Exception {
        mvc.perform(post("/api/v1/session/login").param("username", "inventory").param("password", "forgeflow-demo"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/session/login").with(csrf()).param("username", "inventory").param("password", "incorrect"))
            .andExpect(status().isUnauthorized());
    }

    private MockHttpSession signIn() throws Exception {
        var result = mvc.perform(post("/api/v1/session/login").with(csrf())
                .param("username", "inventory").param("password", "forgeflow-demo"))
            .andExpect(status().isNoContent()).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return session;
    }
}
