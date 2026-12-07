package com.forgeflow.factory;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ScheduleProposalTest {
    @Autowired ScheduleProposalService proposals;
    @Autowired JdbcTemplate jdbc;
    private static LocalDateTime at(int hour) { return LocalDateTime.of(2027, 1, 12, hour, 0); }
    private void published() {
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (991,'PUBLISHED','FIRST_FIT',0,3,'CUT-1048')");
    }
    @Test void previewDoesNotWriteAndPublicationCommits() {
        published();
        var version = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
        var draft = proposals.generate("manager", new ScheduleProposalService.Request(at(9), at(17), 3600));
        assertThat(draft.result().assignments()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1048'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class)).isEqualTo(version);
        proposals.publish("manager", draft.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1048' AND status='ASSIGNED'", Integer.class)).isEqualTo(1);
    }
    @Test void staleDraftIsRejected() {
        published();
        var draft = proposals.generate("manager", new ScheduleProposalService.Request(at(9), at(17), 3600));
        jdbc.update("UPDATE factory_planning_state SET planning_version=planning_version+1 WHERE factory_id=1");
        assertThatThrownBy(() -> proposals.publish("manager", draft.id())).hasMessageContaining("stale");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1048'", Integer.class)).isZero();
    }
    @Test void workerCannotGenerate() {
        assertThatThrownBy(() -> proposals.generate("worker", new ScheduleProposalService.Request(at(9), at(17), 3600)))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void previewAndPublicationUseOvernightBreakAndHolidayRules() {
        published();
        jdbc.update("UPDATE employees SET shift_start='22:00',shift_end='06:00' WHERE id=1");
        jdbc.update("UPDATE employees SET department='Sales' WHERE id=2");
        jdbc.update("INSERT INTO factory_shift_breaks VALUES ('22:00','06:00','02:00','02:30')");
        var start=LocalDateTime.parse("2027-01-13T01:45:00");
        var draft=proposals.generate("manager",new ScheduleProposalService.Request(start,LocalDateTime.parse("2027-01-13T04:00:00"),1800));
        assertThat(draft.result().assignments().getFirst().start()).isEqualTo(LocalDateTime.parse("2027-01-13T02:30:00"));
        proposals.publish("manager",draft.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1048' AND status='ASSIGNED'",Integer.class)).isEqualTo(1);
    }

}
