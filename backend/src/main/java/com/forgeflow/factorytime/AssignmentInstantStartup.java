package com.forgeflow.factorytime;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="forgeflow.instant.migrate-on-start",havingValue="true",matchIfMissing=true)
class AssignmentInstantStartup implements ApplicationRunner {
    private final AssignmentInstantMigration migration;
    AssignmentInstantStartup(AssignmentInstantMigration migration) { this.migration=migration; }
    @Override public void run(ApplicationArguments args) { migration.migrate(); }
}
