package com.forgeflow.factorytime;

import com.forgeflow.auth.FactoryAccess;
import java.security.Principal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo & !oracle")
@ConditionalOnProperty(name = "forgeflow.demo.clock-control", havingValue = "true")
class DemoClockController {
    private final FactoryAccess access;
    private final FactoryTime time;

    DemoClockController(FactoryAccess access, FactoryTime time) {
        this.access = access;
        this.time = time;
    }

    record Advance(LocalDateTime factoryTime) {}

    @PostMapping("/api/v1/demo/clock")
    Map<String, Instant> advance(Principal principal, @RequestBody Advance input) {
        var actor = access.actor(principal.getName());
        actor.require(actor.manager());
        if (input.factoryTime() == null) throw new IllegalArgumentException("Choose a factory-local time for the replay.");
        return Map.of("now", time.advanceDemo(time.instant(input.factoryTime())));
    }
}
