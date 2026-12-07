package com.forgeflow.auth;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    private final FactoryAccess access;

    private final boolean demo;
    SessionController(FactoryAccess access, @Value("${forgeflow.demo-access:false}") boolean demo) {
        this.access = access;
        this.demo = demo;
    }

    @GetMapping("/api/v1/session/csrf")
    Map<String, Object> csrf(CsrfToken token) {
        return Map.of("csrfToken", token.getToken(), "demo", demo);
    }

    @GetMapping("/api/v1/session")
    SessionDetails session(Authentication authentication, CsrfToken csrfToken) {
        var actor = access.actor(authentication.getName());
        return new SessionDetails(actor.username(), actor.role(), csrfToken.getToken(),
            actor.department(), actor.cutting(), actor.manager(), actor.employeeId(),
            actor.quality(), actor.financeView(), actor.financeRecord(), actor.financeReverse(), actor.salesApproval(), actor.procurement());
    }

    record SessionDetails(String username, String role, String csrfToken, String department,
                          boolean canPlan, boolean factoryManager, long employeeId,
                          boolean canInspect, boolean canViewFinance, boolean canRecordFinance,
                          boolean canReverseFinance, boolean canApproveQuote, boolean canProcure) {}
}
