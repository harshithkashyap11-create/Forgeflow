package com.forgeflow.oracle;

import com.forgeflow.assignments.AssignmentConflictException;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in destructive fixture operations, only against an explicitly named disposable Oracle schema. */
@SpringBootTest
@ActiveProfiles("oracle")
@EnabledIfEnvironmentVariable(named="FORGEFLOW_ORACLE_TEST", matches="1")
class OracleAssignmentRaceTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired AssignmentService assignments;
    @Test void competingAssignmentsUseSeparateTransactionsAndOnlyOneWins() throws Exception {
        String schema = jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM DUAL", String.class);
        String sessionUser = jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM DUAL", String.class);
        if (schema == null || !schema.startsWith("FF_TEST_") || !schema.equals(sessionUser)) throw new IllegalStateException("Oracle verification requires a disposable FF_TEST_ schema.");
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        String a = "VF" + tag + "A", b = "VF" + tag + "B";
        long employee = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM employees", Long.class);
        long machine = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM machines", Long.class);
        var gate = new CountDownLatch(1);
        try {
            jdbc.update("INSERT INTO employees (id,name,department,skill,shift_start,shift_end) VALUES (?,'Verification','Cutting','CUTTING','09:00','18:00')", employee);
            jdbc.update("INSERT INTO machines (id,name,skill,active) VALUES (?,'Verification','CUTTING',1)", machine);
            for (String code : new String[]{a,b}) jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,'CUTTING',1)",code,"Verification");
            var start = LocalDateTime.of(2035,1,12,10,0);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Callable<Boolean> first = () -> attempt(gate, new AssignmentRequest(a,employee,machine,start,start.plusHours(1)));
                Callable<Boolean> second = () -> attempt(gate, new AssignmentRequest(b,employee,machine,start,start.plusHours(1)));
                var x = pool.submit(first); var y = pool.submit(second); gate.countDown();
                assertThat((x.get(20,TimeUnit.SECONDS) ? 1 : 0) + (y.get(20,TimeUnit.SECONDS) ? 1 : 0)).isEqualTo(1);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order IN (?,?)",Integer.class,a,b)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignment_audit WHERE work_order IN (?,?)",Integer.class,a,b)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM assignment_audit WHERE work_order IN (?,?)",a,b);
            jdbc.update("DELETE FROM assignments WHERE work_order IN (?,?)",a,b);
            jdbc.update("DELETE FROM work_orders WHERE code IN (?,?)",a,b);
            jdbc.update("DELETE FROM machines WHERE id=? AND name='Verification'",machine);
            jdbc.update("DELETE FROM employees WHERE id=? AND name='Verification'",employee);
        }
    }
    private boolean attempt(CountDownLatch gate, AssignmentRequest request) throws Exception {
        gate.await();
        try { assignments.create(request,"oracle-verification"); return true; }
        catch (AssignmentConflictException expected) { return false; }
    }
}
