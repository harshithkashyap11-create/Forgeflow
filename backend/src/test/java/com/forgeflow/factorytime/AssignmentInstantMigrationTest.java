package com.forgeflow.factorytime;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"forgeflow.factory.zone=America/New_York", "forgeflow.instant.migrate-on-start=false"})
@ActiveProfiles("test")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AssignmentInstantMigrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired AssignmentInstantMigration migration;
    @Test void resolvesLegacyAssignmentsAndPersistsTheirZone() {
        migration.migrate();
        assertThat(jdbc.queryForObject("SELECT start_epoch FROM assignments WHERE work_order='CUT-1042'",Long.class))
            .isEqualTo(Instant.parse("2027-01-12T15:00:00Z").getEpochSecond());
        assertThat(jdbc.queryForObject("SELECT zone_id FROM factory_time_config WHERE factory_id=1",String.class)).isEqualTo("America/New_York");
        migration.migrate();
    }
    @Test void convertsUnambiguousLegacyProductionStartWithoutChangingAccumulatedTime() {
        jdbc.update("""
            INSERT INTO production_runs (assignment_id,active_since,active_seconds)
            SELECT id,TIMESTAMP '2024-11-03 00:30:00',123 FROM assignments WHERE work_order='CUT-1042'
            """);
        migration.migrate();
        assertThat(jdbc.queryForObject("SELECT active_epoch FROM production_runs", Long.class))
            .isEqualTo(Instant.parse("2024-11-03T04:30:00Z").getEpochSecond());
        assertThat(jdbc.queryForObject("SELECT active_seconds FROM production_runs", Long.class)).isEqualTo(123);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_runs WHERE active_since IS NOT NULL", Integer.class)).isZero();
    }

    @Test void ambiguousLegacyTimestampAbortsAllChanges() {
        jdbc.update("INSERT INTO assignments (work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by) VALUES ('CUT-1048',2,2,TIMESTAMP '2024-11-03 01:30:00',TIMESTAMP '2024-11-03 02:30:00','ASSIGNED','test')");
        assertThatThrownBy(() -> migration.migrate()).isInstanceOf(IllegalStateException.class).hasMessageContaining("ambiguous");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE start_epoch IS NOT NULL",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_time_config",Integer.class)).isZero();
    }
    @Test void ambiguousClockAlsoBlocksAnAlreadyMigratedAssignmentSchema() {
        migration.migrate();
        long version = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
        jdbc.update("INSERT INTO production_runs (assignment_id,active_since) SELECT id,TIMESTAMP '2024-11-03 01:30:00' FROM assignments WHERE work_order='CUT-1042'");
        assertThatThrownBy(() -> migration.migrate()).isInstanceOf(IllegalStateException.class).hasMessageContaining("ambiguous");
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class)).isEqualTo(version);
    }
    @Test void ambiguousActiveProductionClockAbortsMigration() {
        jdbc.update("INSERT INTO production_runs (assignment_id,active_since) SELECT id,TIMESTAMP '2024-11-03 01:30:00' FROM assignments WHERE work_order='CUT-1042'");
        assertThatThrownBy(() -> migration.migrate()).isInstanceOf(IllegalStateException.class).hasMessageContaining("ambiguous");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE start_epoch IS NOT NULL",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_time_config", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_runs WHERE active_since IS NOT NULL", Integer.class)).isEqualTo(1);
    }

}
