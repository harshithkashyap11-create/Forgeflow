package com.forgeflow.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    @GetMapping("/api/v1/session")
    SessionDetails session(Authentication authentication, CsrfToken csrfToken) {
        String role = authentication.getAuthorities().iterator().next().getAuthority().substring("ROLE_".length());
        return new SessionDetails(authentication.getName(), role, csrfToken.getToken());
    }

    record SessionDetails(String username, String role, String csrfToken) {}
}
