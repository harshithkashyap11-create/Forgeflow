package com.forgeflow.auth;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workforce/accounts")
class AccountController {
    private final AccountAdministration accounts;

    AccountController(AccountAdministration accounts) { this.accounts = accounts; }

    @GetMapping
    List<Map<String, Object>> list(Principal principal) { return accounts.list(principal.getName()); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> provision(Principal principal, @RequestBody AccountAdministration.Provision input) {
        String username = accounts.username(input);
        String hash = accounts.prepare(principal.getName(), input);
        accounts.provision(principal.getName(), input, username, hash);
        return Map.of("username", username);
    }

    @GetMapping("/responsibilities")
    List<Map<String, Object>> responsibilities(Principal actor) {
        return accounts.responsibilities(actor.getName());
    }

    record Responsibilities(List<String> responsibilities) {}

    @PutMapping("/{username}/responsibilities")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assignResponsibilities(Principal actor, @PathVariable String username, @RequestBody Responsibilities input) {
        accounts.updateResponsibilities(actor.getName(), username, input.responsibilities());
    }

    record AccountState(boolean enabled) {}

    @PutMapping("/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void state(Principal principal, @PathVariable String username, @RequestBody AccountState input) {
        accounts.setEnabled(principal.getName(), username, input.enabled());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException input) { return Map.of("message", input.getMessage()); }
}
