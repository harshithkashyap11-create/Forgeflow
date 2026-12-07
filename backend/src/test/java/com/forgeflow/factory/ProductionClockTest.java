package com.forgeflow.factory;

import com.forgeflow.factorytime.FactoryTime;
import java.time.Instant;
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
}
