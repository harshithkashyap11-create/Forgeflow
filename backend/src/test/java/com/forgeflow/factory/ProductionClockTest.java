package com.forgeflow.factory;

import com.forgeflow.factorytime.FactoryTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(properties = "forgeflow.factory.zone=America/New_York")
@ActiveProfiles("test")
@Transactional
class ProductionClockTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ProductionService production;
    @Autowired RepairProposalService repairs;
    @MockitoSpyBean FactoryTime time;

    @ParameterizedTest
    @CsvSource({
        "2024-03-10T06:55:00Z,2024-03-10T07:05:00Z",
        "2024-11-03T05:55:00Z,2024-11-03T06:05:00Z"
    })
    void recordsTenElapsedMinutesAcrossGapAndFold(String activeFrom, String pausedAt) {
        long job = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1042'", Long.class);
        jdbc.update("""
            INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order)
            VALUES (501,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')
            """);
        jdbc.update("UPDATE assignments SET start_epoch=? WHERE id=?", Instant.parse(activeFrom).getEpochSecond(), job);
        doReturn(Instant.parse(activeFrom)).when(time).nowInstant();
        assertThat(production.transition("worker", job, "start").status()).isEqualTo("IN_PROGRESS");
        doReturn(Instant.parse(pausedAt)).when(time).nowInstant();
        assertThat(production.transition("worker", job, "pause").status()).isEqualTo("PAUSED");
        assertThat(jdbc.queryForObject("SELECT active_seconds FROM production_runs WHERE assignment_id=?", Long.class, job))
            .isEqualTo(600);
        assertThat(jdbc.queryForObject("SELECT active_epoch FROM production_runs WHERE assignment_id=?", Long.class, job))
            .isNull();
    }

    @Test void rejectsEarlyStartAndProtectsAnOverrunningBookingUntilExplicitRepair() {
        long first = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1042'", Long.class);
        var start = Instant.ofEpochSecond(jdbc.queryForObject("SELECT start_epoch FROM assignments WHERE id=?", Long.class, first));
        var handover = Instant.ofEpochSecond(jdbc.queryForObject("SELECT end_epoch FROM assignments WHERE id=?", Long.class, first));
        jdbc.update("""
            INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order)
            VALUES (501,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')
            """);
        jdbc.update("""
            INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order)
            VALUES (502,'PUBLISHED','FIRST_FIT',0,3,'CUT-1048')
            """);
        jdbc.update("""
            INSERT INTO assignments (work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by,start_epoch,end_epoch)
            VALUES ('CUT-1048',1,1,?,?,'ASSIGNED','fixture',?,?)
            """, time.local(handover), time.local(handover.plusSeconds(3600)), handover.getEpochSecond(),
            handover.plusSeconds(3600).getEpochSecond());
        long following = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1048'", Long.class);
        doReturn(start.minusSeconds(1)).when(time).nowInstant();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> production.transition("worker",first,"start"))
            .hasMessageContaining("scheduled start");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_runs WHERE assignment_id=?", Integer.class, first)).isZero();
        doReturn(start).when(time).nowInstant();
        assertThat(production.transition("worker",first,"start").timing().actualStartedAt()).isEqualTo(start);
        doReturn(handover.plusSeconds(60)).when(time).nowInstant();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> production.transition("worker",following,"start"))
            .hasMessageContaining("started or paused work");
        var active = production.jobs("worker").stream().filter(job -> job.id()==first).findFirst().orElseThrow();
        assertThat(active.timing().overrun()).isTrue();

        var repair = repairs.preview("manager", new RepairProposalService.Request("DELAY",following,
            time.local(handover.plusSeconds(120)),time.local(handover.plusSeconds(60)),time.local(handover.plusSeconds(10800)),
            "The current operation has overrun its slot."));
        assertThat(repair.protectedJobs()).extracting(FactoryRecords.Job::id).contains(first);
        assertThat(repair.result().assignments()).hasSize(1);
        assertThat(repair.result().assignments().getFirst().employeeId()).isEqualTo(2);
        assertThat(repair.result().assignments().getFirst().machineId()).isEqualTo(2);
        assertThat(production.transition("worker",first,"pause").timing().lastPausedAt()).isEqualTo(handover.plusSeconds(60));
        doReturn(handover.plusSeconds(90)).when(time).nowInstant();
        assertThat(production.transition("worker",first,"resume").timing().lastResumedAt()).isEqualTo(handover.plusSeconds(90));
    }

    @Test void anActiveRunKeepsItsStartingLabourAndMachineRates() {
        long job = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1042'", Long.class);
        jdbc.update("""
            INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order)
            VALUES (501,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')
            """);
        jdbc.update("""
            INSERT INTO factory_profile_revisions (name,address,currency,operating_status,labour_rate,machine_rate,effective_epoch,actor)
            VALUES ('Fictional Works','Test address','INR','ACTIVE',250,125,1,'test')
            """);
        jdbc.update("UPDATE assignments SET start_epoch=? WHERE id=?", Instant.parse("2024-11-03T05:55:00Z").getEpochSecond(), job);
        doReturn(Instant.parse("2024-11-03T05:55:00Z")).when(time).nowInstant();
        production.transition("worker", job, "start");
        jdbc.update("""
            INSERT INTO factory_profile_revisions (name,address,currency,operating_status,labour_rate,machine_rate,effective_epoch,actor)
            VALUES ('Fictional Works','Test address','INR','ACTIVE',500,200,2,'test')
            """);
        doReturn(Instant.parse("2024-11-03T06:05:00Z")).when(time).nowInstant();
        production.transition("worker", job, "pause");
        var snapshot = jdbc.queryForMap("""
            SELECT p.labour_rate,p.machine_rate FROM production_runs r
            JOIN factory_profile_revisions p ON p.revision=r.rate_revision WHERE r.assignment_id=?
            """, job);
        assertThat((java.math.BigDecimal) snapshot.get("LABOUR_RATE")).isEqualByComparingTo("250");
        assertThat((java.math.BigDecimal) snapshot.get("MACHINE_RATE")).isEqualByComparingTo("125");
    }
}
