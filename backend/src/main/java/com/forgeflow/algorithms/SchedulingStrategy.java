package com.forgeflow.algorithms;

import com.forgeflow.factorytime.AvailabilityRules;
import java.time.*;
import java.util.List;
import java.util.Set;

/** Inputs are factory-local; algorithms resolve them strictly to instants in the configured zone. */
public interface SchedulingStrategy {
    record Job(String workOrder,String skill,long durationSeconds) {}
    record Employee(long id,Set<String> skills,LocalTime shiftStart,LocalTime shiftEnd,
                    List<AvailabilityRules.Break> breaks, Set<LocalDate> leave) {
        public Employee(long id,String skill,LocalTime start,LocalTime end) {
            this(id,skill,start,end,List.of());
        }
        public Employee(long id,String skill,LocalTime start,LocalTime end,List<AvailabilityRules.Break> breaks) {
            this(id,Set.of(skill),start,end,breaks,Set.of());
        }
    }
    record Machine(long id, Set<String> skills) {
        public Machine(long id, String skill) { this(id, Set.of(skill)); }
    }
    record Booking(long employeeId,long machineId,LocalDateTime start,LocalDateTime end) {}
    record Input(LocalDateTime start,LocalDateTime end,List<Job> jobs,List<Employee> employees,
                 List<Machine> machines,List<Booking> bookings,ZoneId zone,Set<LocalDate> holidays) {
        public Input(LocalDateTime start,LocalDateTime end,List<Job> jobs,List<Employee> employees,List<Machine> machines,List<Booking> bookings) {
            this(start,end,jobs,employees,machines,bookings,ZoneId.of("Asia/Kolkata"),Set.of());
        }
    }
    record Placement(String workOrder,long employeeId,long machineId,LocalDateTime start,LocalDateTime end) {}
    record Unscheduled(String workOrder,String reason) {}
    record Result(List<Placement> assignments,List<Unscheduled> unscheduled,boolean limitReached) {}
    Result schedule(Input input);
}
