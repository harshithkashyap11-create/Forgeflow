package com.forgeflow.algorithms;

import com.forgeflow.factorytime.AvailabilityRules;
import java.time.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Earliest feasible slot on the instant timeline, deterministic by job and resource ID. */
public final class GreedyScheduler implements SchedulingStrategy {
    private static final long MAX_OPERATIONS=2_000_000;
    private static final int MAX_RESOURCES = 200;
    private static final int MAX_BOOKINGS = 5000;
    private static final int MAX_WINDOW_DAYS = 7;

    public record Limits(long operations, int jobsAndResources, int bookings, int windowDays) {}
    public static Limits limits() {
        return new Limits(MAX_OPERATIONS, MAX_RESOURCES, MAX_BOOKINGS, MAX_WINDOW_DAYS);
    }

    private record Reservation(long employee,long machine,Instant start,Instant end) {}
    @Override public Result schedule(Input input) {
        if (input==null || input.start()==null || input.end()==null || input.zone()==null || input.holidays()==null
            || !input.start().isBefore(input.end()) || input.start().getNano()!=0 || input.end().getNano()!=0
            || input.start().getYear()<1 || input.end().getYear()>9999 || input.jobs().size()>MAX_RESOURCES
            || input.employees().size()>MAX_RESOURCES || input.machines().size()>MAX_RESOURCES || input.bookings().size()>MAX_BOOKINGS)
            throw new IllegalArgumentException("Use a valid whole-second window and at most 200 jobs and resources.");
        var rules=new AvailabilityRules();
        Instant from=rules.resolve(input.start(),input.zone()), until=rules.resolve(input.end(),input.zone());
        if (!from.isBefore(until) || Duration.between(from,until).compareTo(Duration.ofDays(MAX_WINDOW_DAYS))>0)
            throw new IllegalArgumentException("Use a planning window of at most seven days.");
        var jobs=input.jobs().stream().sorted(Comparator.comparing(Job::workOrder)).toList();
        if (jobs.stream().anyMatch(j->j.durationSeconds()<1 || j.durationSeconds()>86400)
            || jobs.stream().map(Job::workOrder).distinct().count()!=jobs.size())
            throw new IllegalArgumentException("Jobs need unique codes and durations of 1–86400 seconds.");
        var employees=input.employees().stream().sorted(Comparator.comparingLong(Employee::id)).toList();
        var machines=input.machines().stream().sorted(Comparator.comparingLong(Machine::id)).toList();
        var reservations=new ArrayList<Reservation>();
        for (var b:input.bookings()) reservations.add(new Reservation(b.employeeId(),b.machineId(),rules.resolve(b.start(),input.zone()),rules.resolve(b.end(),input.zone())));
        var assigned=new ArrayList<Placement>(); var unscheduled=new ArrayList<Unscheduled>();
        long operations=0;
        for (int index=0;index<jobs.size();index++) {
            var job=jobs.get(index);
            var eligibleEmployees=employees.stream().filter(e->e.skills().contains(job.skill())).toList();
            var eligibleMachines=machines.stream().filter(m->m.skills().contains(job.skill())).toList();
            if (eligibleEmployees.isEmpty()) { unscheduled.add(new Unscheduled(job.workOrder(),"No available employee with the required skill and department.")); continue; }
            if (eligibleMachines.isEmpty()) { unscheduled.add(new Unscheduled(job.workOrder(),"No available compatible machine.")); continue; }
            Placement best=null; Instant bestInstant=null;
            for (var employee:eligibleEmployees) for (var machine:eligibleMachines) {
                var shift=new AvailabilityRules.Shift(employee.shiftStart(),employee.shiftEnd(),employee.breaks());
                var unavailable = new java.util.HashSet<>(input.holidays());
                unavailable.addAll(employee.leave());
                for (var window:rules.windows(shift,unavailable,input.zone(),from,until)) {
                    Instant candidate=window.start();
                    while (!candidate.plusSeconds(job.durationSeconds()).isAfter(window.end())) {
                        if (++operations>MAX_OPERATIONS || Thread.currentThread().isInterrupted()) return limited(jobs,index,assigned,unscheduled);
                        Instant end=candidate.plusSeconds(job.durationSeconds()), next=null;
                        for (var b:reservations) {
                            if (++operations>MAX_OPERATIONS || Thread.currentThread().isInterrupted()) return limited(jobs,index,assigned,unscheduled);
                            if ((b.employee()==employee.id() || b.machine()==machine.id()) && rules.overlaps(candidate,end,b.start(),b.end())
                                && (next==null || b.end().isAfter(next))) next=b.end();
                        }
                        if (next!=null) { candidate=next; continue; }
                        LocalDateTime localStart=LocalDateTime.ofInstant(candidate,input.zone()), localEnd=LocalDateTime.ofInstant(end,input.zone());
                        if (input.zone().getRules().getValidOffsets(localStart).size()!=1 || input.zone().getRules().getValidOffsets(localEnd).size()!=1) {
                            LocalDateTime ambiguous=input.zone().getRules().getValidOffsets(localStart).size()!=1?localStart:localEnd;
                            var transition=input.zone().getRules().getTransition(ambiguous);
                            candidate=rules.resolve(transition.getDateTimeBefore(),input.zone());
                            continue;
                        }
                        if (bestInstant==null || candidate.isBefore(bestInstant)) {
                            best=new Placement(job.workOrder(),employee.id(),machine.id(),localStart,localEnd); bestInstant=candidate;
                        }
                        break;
                    }
                }
            }
            if (best==null) unscheduled.add(new Unscheduled(job.workOrder(),"No slot fits the shift, breaks, leave, holidays and resource commitments."));
            else { assigned.add(best); reservations.add(new Reservation(best.employeeId(),best.machineId(),bestInstant,bestInstant.plusSeconds(job.durationSeconds()))); }
        }
        return new Result(List.copyOf(assigned),List.copyOf(unscheduled),false);
    }
    private Result limited(List<Job> jobs,int current,List<Placement> assigned,List<Unscheduled> unscheduled) {
        for (int i=current;i<jobs.size();i++) unscheduled.add(new Unscheduled(jobs.get(i).workOrder(),"Search stopped at its configured operation limit or was interrupted; feasibility is unknown."));
        return new Result(List.copyOf(assigned),List.copyOf(unscheduled),true);
    }
}
