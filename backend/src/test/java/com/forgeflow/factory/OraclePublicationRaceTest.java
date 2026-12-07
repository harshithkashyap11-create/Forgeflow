package com.forgeflow.factory;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

/** Opt-in integration test; only use with a disposable Oracle demo schema. */
@SpringBootTest
@ActiveProfiles("oracle")
@EnabledIfEnvironmentVariable(named="FORGEFLOW_ORACLE_TEST", matches="1")
class OraclePublicationRaceTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ScheduleProposalService schedules;
    @Test void concurrentPublicationCommitsOnlyOneReviewedDraft() throws Exception {
        String schema=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM DUAL",String.class);
        String user=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM DUAL",String.class);
        if (schema==null || !schema.startsWith("FF_TEST_") || !schema.equals(user))
            throw new IllegalStateException("Oracle verification requires a disposable FF_TEST_ schema.");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_plans WHERE status='PUBLISHED'",Integer.class)!=0)
            throw new IllegalStateException("Use a fresh demo schema without published plans.");
        String code="VP"+UUID.randomUUID().toString().replace("-","").substring(0,16).toUpperCase();
        long plan=jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_plans",Long.class);
        long audit=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM factory_audit",Long.class);
        try {
            jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,'CUTTING',1)",code,"Verification");
            jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (?,'PUBLISHED','FIRST_FIT',0,3,?)",plan,code);
            var start=LocalDateTime.of(2035,1,12,9,0);
            var draft=schedules.generate("manager",new ScheduleProposalService.Request(start,start.plusHours(9),3600));
            assertThat(draft.result().assignments()).hasSize(1);
            var gate=new CountDownLatch(1);
            try (var pool=Executors.newFixedThreadPool(2)) {
                Callable<Boolean> submit=()->{ gate.await(); try { schedules.publish("manager",draft.id()); return true; }
                    catch (org.springframework.web.server.ResponseStatusException expected) { return false; } };
                var one=pool.submit(submit); var two=pool.submit(submit); gate.countDown();
                assertThat((one.get(20,TimeUnit.SECONDS)?1:0)+(two.get(20,TimeUnit.SECONDS)?1:0)).isEqualTo(1);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order=? AND status='ASSIGNED'",Integer.class,code)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit WHERE work_order=?",Integer.class,code)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit WHERE id>? AND action='SCHEDULE_PUBLISHED'",Integer.class,audit)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM assignment_audit WHERE work_order=?",code);
            jdbc.update("DELETE FROM assignments WHERE work_order=?",code);
            jdbc.update("DELETE FROM factory_audit WHERE id>? AND action='SCHEDULE_PUBLISHED' AND actor='manager'",audit);
            jdbc.update("DELETE FROM factory_plans WHERE id=? AND work_order=?",plan,code);
            jdbc.update("DELETE FROM work_orders WHERE code=?",code);
        }
    }
}
