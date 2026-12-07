package com.forgeflow.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    private final FactoryAccess access;

    SessionController(FactoryAccess access) {
        this.access = access;
    }

    @GetMapping("/api/v1/session")
    SessionDetails session(Authentication authentication, CsrfToken csrfToken) {
        var actor = access.actor(authentication.getName());
        return new SessionDetails(actor.username(), actor.role(), csrfToken.getToken(),
            actor.department(), actor.cutting(), actor.manager(), actor.employeeId());
    }

    record SessionDetails(String username, String role, String csrfToken, String department,
                          boolean canPlan, boolean factoryManager, long employeeId) {}
}
