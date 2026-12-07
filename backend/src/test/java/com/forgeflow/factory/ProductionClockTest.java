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
        doReturn(Instant.parse(activeFrom)).when(time).nowInstant();
        assertThat(production.transition("worker", job, "start").status()).isEqualTo("IN_PROGRESS");
        doReturn(Instant.parse(pausedAt)).when(time).nowInstant();
        assertThat(production.transition("worker", job, "pause").status()).isEqualTo("PAUSED");
        assertThat(jdbc.queryForObject("SELECT active_seconds FROM production_runs WHERE assignment_id=?", Long.class, job))
            .isEqualTo(600);
        assertThat(jdbc.queryForObject("SELECT active_epoch FROM production_runs WHERE assignment_id=?", Long.class, job))
            .isNull();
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
