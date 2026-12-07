package com.forgeflow.factory;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RepairProposalTest {
    @Autowired RepairProposalService repair;
    @Autowired JdbcTemplate jdbc;
    @BeforeEach void publishedWork() {
        jdbc.update("INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order) VALUES (992,'PUBLISHED','FIRST_FIT',0,3,'CUT-1042')");
    }
    static LocalDateTime at(int hour) { return LocalDateTime.of(2027,1,12,hour,0); }
    @Test void unavailableMachineIsPreviewedThenReplacedWithAudit() {
        var draft = repair.preview("manager", new RepairProposalService.Request("MACHINE",1L,null,at(9),at(18),"Saw failed"));
        assertThat(draft.affected()).hasSize(1);
        assertThat(draft.result().assignments()).hasSize(1);
        assertThat(draft.result().assignments().getFirst().machineId()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE id=?", String.class, draft.affected().getFirst().id())).isEqualTo("ASSIGNED");
        repair.publish("manager", draft.id());
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE id=?", String.class, draft.affected().getFirst().id())).isEqualTo("REPLACED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit WHERE action='SCHEDULE_REPAIR'", Integer.class)).isEqualTo(1);
    }
    @Test void startedWorkIsNeverReassigned() {
        jdbc.update("UPDATE assignments SET status='IN_PROGRESS' WHERE work_order='CUT-1042'");
        var draft = repair.preview("manager", new RepairProposalService.Request("EMPLOYEE",1L,null,at(9),at(18),"Unavailable"));
        assertThat(draft.affected()).isEmpty();
        assertThat(draft.protectedJobs()).hasSize(1);
        assertThatThrownBy(() -> repair.publish("manager", draft.id())).hasMessageContaining("no changes");
    }
    @Test void delayAndStaleVersion() {
        Long id = jdbc.queryForObject("SELECT id FROM assignments WHERE work_order='CUT-1042'", Long.class);
        var draft = repair.preview("manager", new RepairProposalService.Request("DELAY",id,at(13),at(9),at(18),"Late delivery"));
        assertThat(draft.result().assignments().getFirst().start()).isEqualTo(at(13));
        jdbc.update("UPDATE factory_planning_state SET planning_version=planning_version+1 WHERE factory_id=1");
        assertThatThrownBy(() -> repair.publish("manager", draft.id())).hasMessageContaining("stale");
    }
    @Test void employeeScenarioIsReadOnlyAndUsesTheSameEngine() {
        var before = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
        var count = jdbc.queryForObject("SELECT COUNT(*) FROM assignments", Integer.class);
        var audit = jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit", Integer.class);
        var orders = jdbc.queryForList("SELECT * FROM factory_orders ORDER BY id");
        var stock = jdbc.queryForList("SELECT * FROM stock_units ORDER BY id");
        var plans = jdbc.queryForList("SELECT * FROM factory_plans ORDER BY id");
        var movements = jdbc.queryForList("SELECT * FROM stock_movements ORDER BY id");
        var input = new RepairProposalService.Request("EMPLOYEE",1L,null,at(9),at(18),"Staff absence");
        var scenario = repair.scenario("manager", input);
        var proposal = repair.preview("manager", input);
        assertThat(scenario.id()).isNull();
        assertThat(scenario.result()).isEqualTo(proposal.result());
        assertThat(scenario.result().assignments().getFirst().employeeId()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments", Integer.class)).isEqualTo(count);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit", Integer.class)).isEqualTo(audit);
        assertThat(jdbc.queryForList("SELECT * FROM factory_orders ORDER BY id")).isEqualTo(orders);
        assertThat(jdbc.queryForList("SELECT * FROM stock_units ORDER BY id")).isEqualTo(stock);
        assertThat(jdbc.queryForList("SELECT * FROM factory_plans ORDER BY id")).isEqualTo(plans);
        assertThat(jdbc.queryForList("SELECT * FROM stock_movements ORDER BY id")).isEqualTo(movements);
    }
    @Test void infeasibleRepairCannotCancelExistingAssignment() {
        jdbc.update("UPDATE machines SET active=0 WHERE id=2");
        var draft = repair.preview("manager", new RepairProposalService.Request("MACHINE",1L,null,at(9),at(18),"Saw failed"));
        assertThat(draft.unscheduled()).isEqualTo(1);
        assertThatThrownBy(() -> repair.publish("manager", draft.id())).hasMessageContaining("unscheduled");
        assertThat(jdbc.queryForObject("SELECT status FROM assignments WHERE work_order='CUT-1042'", String.class)).isEqualTo("ASSIGNED");
    }
}
