package com.forgeflow.factory;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PublicationTransactionTest {
    @Autowired ScheduleProposalService schedules;
    @Autowired RepairProposalService repairs;
    @Autowired JdbcTemplate jdbc;
    static LocalDateTime at(int h) { return LocalDateTime.of(2027,1,12,h,0); }
    @BeforeEach void published() {
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (981,'PUBLISHED','FIRST_FIT',0,3,'CUT-1048')");
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (982,'PUBLISHED','FIRST_FIT',0,3,'CUT-1049')");
    }
    @Test void laterValidationFailureRollsBackEarlierAssignmentAndAudit() {
        var draft=schedules.generate("manager",new ScheduleProposalService.Request(at(9),at(18),3600));
        assertThat(draft.result().assignments()).hasSize(2);
        assertThat(draft.result().assignments().get(0).machineId()).isEqualTo(1);
        assertThat(draft.result().assignments().get(1).machineId()).isEqualTo(2);
        // Simulate a writer bypassing the version protocol to force failure after the first insert.
        jdbc.update("UPDATE machines SET active=0 WHERE id=2");
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit",Integer.class);
        assertThatThrownBy(()->schedules.publish("manager",draft.id())).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order IN ('CUT-1048','CUT-1049')",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit",Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class)).isEqualTo(draft.version());
    }
    @Test void concurrentPublishAttemptsUseSeparateTransactions() throws Exception {
        var draft=schedules.generate("manager",new ScheduleProposalService.Request(at(9),at(18),3600));
        var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var jobs=java.util.stream.IntStream.range(0,2).mapToObj(i->pool.submit(()->{
                start.await(); try { schedules.publish("manager",draft.id()); return true; } catch (RuntimeException e) { return false; }
            })).toList();
            start.countDown();
            assertThat(jobs.get(0).get() ^ jobs.get(1).get()).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order IN ('CUT-1048','CUT-1049') AND status='ASSIGNED'",Integer.class)).isEqualTo(2);
    }
    @Test void failedRepairRollsBackReplacementAndAudit() {
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (980,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')");
        var draft=repairs.preview("manager",new RepairProposalService.Request("MACHINE",1L,null,at(9),at(18),"Repair saw"));
        jdbc.update("UPDATE machines SET active=0 WHERE id=2");
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit",Integer.class);
        assertThatThrownBy(()->repairs.publish("manager",draft.id())).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE work_order='CUT-1042'",String.class)).isEqualTo("ASSIGNED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit",Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class)).isEqualTo(draft.version());
    }
    @Test void concurrentRepairAttemptsCommitOnce() throws Exception {
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (980,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')");
        var draft=repairs.preview("manager",new RepairProposalService.Request("MACHINE",1L,null,at(9),at(18),"Repair saw"));
        var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var jobs=java.util.stream.IntStream.range(0,2).mapToObj(i->pool.submit(()->{
                start.await(); try { repairs.publish("manager",draft.id()); return true; } catch (RuntimeException e) { return false; }
            })).toList();
            start.countDown();
            assertThat(jobs.get(0).get() ^ jobs.get(1).get()).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1042' AND status='ASSIGNED'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order='CUT-1042' AND status='REPLACED'",Integer.class)).isEqualTo(1);
    }
}
