package com.forgeflow.algorithms;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;

/** Earliest feasible slot, deterministic by job, then employee and machine ID. */
public final class GreedyScheduler implements SchedulingStrategy {
    private static final long MAX_OPERATIONS = 2_000_000;
    @Override public Result schedule(Input input) {
        if (input == null || input.start() == null || input.end() == null || !input.start().isBefore(input.end())
            || !input.start().toLocalDate().equals(input.end().toLocalDate()) || input.start().getNano() != 0
            || input.end().getNano() != 0 || input.start().getYear() < 1 || input.end().getYear() > 9999
            || input.jobs().size() > 200 || input.employees().size() > 200
            || input.machines().size() > 200 || input.bookings().size() > 5000)
            throw new IllegalArgumentException("Use a whole-second, same-day window and at most 200 jobs and resources.");
        var jobs = input.jobs().stream().sorted(Comparator.comparing(Job::workOrder)).toList();
        if (jobs.stream().anyMatch(j -> j.durationSeconds() < 1 || j.durationSeconds() > 86400)
            || jobs.stream().map(Job::workOrder).distinct().count() != jobs.size())
            throw new IllegalArgumentException("Jobs need unique codes and durations of 1–86400 seconds.");
        var employees = input.employees().stream().sorted(Comparator.comparingLong(Employee::id)).toList();
        var machines = input.machines().stream().sorted(Comparator.comparingLong(Machine::id)).toList();
        var bookings = new ArrayList<>(input.bookings());
        var assigned = new ArrayList<Placement>();
        var unscheduled = new ArrayList<Unscheduled>();
        long operations = 0;
        for (int jobIndex = 0; jobIndex < jobs.size(); jobIndex++) {
            var job = jobs.get(jobIndex);
            var eligibleEmployees = employees.stream().filter(e -> e.skill().equals(job.skill())).toList();
            var eligibleMachines = machines.stream().filter(m -> m.skill().equals(job.skill())).toList();
            if (eligibleEmployees.isEmpty()) { unscheduled.add(new Unscheduled(job.workOrder(), "No available employee with the required skill and department.")); continue; }
            if (eligibleMachines.isEmpty()) { unscheduled.add(new Unscheduled(job.workOrder(), "No available compatible machine.")); continue; }
            Placement best = null;
            for (var employee : eligibleEmployees) for (var machine : eligibleMachines) {
                if (++operations > MAX_OPERATIONS || Thread.currentThread().isInterrupted())
                    return limited(jobs, jobIndex, assigned, unscheduled);
                LocalDateTime candidate = input.start().isAfter(input.start().toLocalDate().atTime(employee.shiftStart()))
                    ? input.start() : input.start().toLocalDate().atTime(employee.shiftStart());
                LocalDateTime deadline = input.end().isBefore(input.end().toLocalDate().atTime(employee.shiftEnd()))
                    ? input.end() : input.end().toLocalDate().atTime(employee.shiftEnd());
                while (!candidate.isAfter(deadline) && Duration.between(candidate, deadline).getSeconds() >= job.durationSeconds()) {
                    var end = candidate.plusSeconds(job.durationSeconds());
                    LocalDateTime next = null;
                    for (var b : bookings) {
                        if (++operations > MAX_OPERATIONS || Thread.currentThread().isInterrupted())
                            return limited(jobs, jobIndex, assigned, unscheduled);
                        if ((b.employeeId() == employee.id() || b.machineId() == machine.id())
                            && b.start().isBefore(end) && b.end().isAfter(candidate)
                            && (next == null || b.end().isAfter(next))) next = b.end();
                    }
                    if (next == null) {
                        var p = new Placement(job.workOrder(), employee.id(), machine.id(), candidate, end);
                        if (best == null || p.start().isBefore(best.start())) best = p;
                        break;
                    }
                    candidate = next;
                }
            }
            if (best == null) unscheduled.add(new Unscheduled(job.workOrder(), "No slot fits the shift, planning window and existing employee/machine commitments."));
            else { assigned.add(best); bookings.add(new Booking(best.employeeId(), best.machineId(), best.start(), best.end())); }
        }
        return new Result(java.util.List.copyOf(assigned), java.util.List.copyOf(unscheduled), false);
    }
    private Result limited(java.util.List<Job> jobs, int current, java.util.List<Placement> assigned,
                           java.util.List<Unscheduled> unscheduled) {
        for (int i = current; i < jobs.size(); i++)
            unscheduled.add(new Unscheduled(jobs.get(i).workOrder(), "Search stopped at its configured operation limit or was interrupted; feasibility is unknown."));
        return new Result(java.util.List.copyOf(assigned), java.util.List.copyOf(unscheduled), true);
    }
}
