package com.forgeflow.algorithms;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** Pure scheduling input and output; timestamps are factory wall time. */
public interface SchedulingStrategy {
    record Job(String workOrder, String skill, long durationSeconds) {}
    record Employee(long id, String skill, LocalTime shiftStart, LocalTime shiftEnd) {}
    record Machine(long id, String skill) {}
    record Booking(long employeeId, long machineId, LocalDateTime start, LocalDateTime end) {}
    record Input(LocalDateTime start, LocalDateTime end, List<Job> jobs, List<Employee> employees,
                 List<Machine> machines, List<Booking> bookings) {}
    record Placement(String workOrder, long employeeId, long machineId, LocalDateTime start, LocalDateTime end) {}
    record Unscheduled(String workOrder, String reason) {}
    record Result(List<Placement> assignments, List<Unscheduled> unscheduled, boolean limitReached) {}
    Result schedule(Input input);
}
