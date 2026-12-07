package com.forgeflow.algorithms;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SchedulingStrategyTest {
    private static LocalDateTime at(int hour) { return LocalDateTime.of(2027, 1, 12, hour, 0); }
    @Test void deterministicSchedulingHonorsSkillsShiftsAndCommitments() {
        var input = new SchedulingStrategy.Input(at(9), at(18),
            List.of(new SchedulingStrategy.Job("B", "CUTTING", 3600), new SchedulingStrategy.Job("A", "CUTTING", 3600)),
            List.of(new SchedulingStrategy.Employee(2, "CUTTING", LocalTime.of(9,0), LocalTime.of(18,0)),
                new SchedulingStrategy.Employee(1, "CUTTING", LocalTime.of(9,0), LocalTime.of(18,0))),
            List.of(new SchedulingStrategy.Machine(1, "CUTTING")),
            List.of(new SchedulingStrategy.Booking(1, 1, at(9), at(10))));
        var scheduler = new GreedyScheduler();
        var result = scheduler.schedule(input);
        assertThat(result).isEqualTo(scheduler.schedule(input));
        assertThat(result.assignments()).extracting(SchedulingStrategy.Placement::workOrder).containsExactly("A", "B");
        assertThat(result.assignments().getFirst().start()).isEqualTo(at(10));
        assertThat(result.assignments().getFirst().employeeId()).isEqualTo(1);
    }
    @Test void explainsMissingResourcesAndNoSlot() {
        var scheduler = new GreedyScheduler();
        var noEmployee = new SchedulingStrategy.Input(at(9), at(18), List.of(new SchedulingStrategy.Job("A", "CUTTING", 3600)),
            List.of(), List.of(new SchedulingStrategy.Machine(1, "CUTTING")), List.of());
        assertThat(scheduler.schedule(noEmployee).unscheduled().getFirst().reason()).contains("employee");
        var noRoom = new SchedulingStrategy.Input(at(9), at(10), noEmployee.jobs(),
            List.of(new SchedulingStrategy.Employee(1, "CUTTING", LocalTime.of(9,0), LocalTime.of(18,0))),
            noEmployee.machines(), List.of(new SchedulingStrategy.Booking(1, 1, at(9), at(10))));
        assertThat(scheduler.schedule(noRoom).unscheduled().getFirst().reason()).contains("slot");
    }
    @Test void reportsInterruptedSearchWithoutClaimingInfeasibility() {
        var input = new SchedulingStrategy.Input(at(9), at(18), List.of(new SchedulingStrategy.Job("A", "CUTTING", 3600)),
            List.of(new SchedulingStrategy.Employee(1,"CUTTING",LocalTime.of(9,0),LocalTime.of(18,0))),
            List.of(new SchedulingStrategy.Machine(1,"CUTTING")), List.of());
        Thread.currentThread().interrupt();
        try {
            var result = new GreedyScheduler().schedule(input);
            assertThat(result.limitReached()).isTrue();
            assertThat(result.unscheduled().getFirst().reason()).contains("feasibility is unknown");
        } finally { Thread.interrupted(); }
    }
}
