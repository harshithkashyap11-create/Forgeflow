package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryStore.state;

@Service
class ScheduleProposalService {
    record Request(LocalDateTime start, LocalDateTime end, long durationSeconds) {}
    record Draft(String id, long version, String owner, Request input, SchedulingStrategy.Result result) {}
    private final FactoryStore store;
    private final AssignmentService assignments;
    private final FactoryTime time;
    private final FactoryCalendar calendar;
    private final Map<String, Draft> drafts = new LinkedHashMap<>();
    ScheduleProposalService(FactoryStore store, AssignmentService assignments, FactoryTime time, FactoryCalendar calendar) { this.store=store; this.assignments=assignments; this.time=time; this.calendar=calendar; }

    Draft generate(String username, Request request) {
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        if (request == null || request.start() == null || request.end() == null || request.durationSeconds() < 1 || request.durationSeconds() > 86400)
            throw new IllegalArgumentException("Choose a planning window and a duration of 1–86400 seconds.");
        long version = store.lock.version();
        var jobs = store.jdbc.query("""
            SELECT w.code,w.required_skill FROM work_orders w JOIN factory_plans p ON p.work_order=w.code
            WHERE p.status='PUBLISHED' AND w.material_ready=1 AND NOT EXISTS
            (SELECT 1 FROM assignments a WHERE a.work_order=w.code AND a.status NOT IN ('CANCELLED','REPLACED')) ORDER BY w.code
            """, (r,n) -> new SchedulingStrategy.Job(r.getString(1),r.getString(2),request.durationSeconds()));
        var employees = store.jdbc.query("""
            SELECT e.id,e.skill,e.shift_start,e.shift_end FROM employees e WHERE e.department='Cutting'
            AND NOT EXISTS (SELECT 1 FROM resource_disruptions d WHERE d.kind='EMPLOYEE' AND d.resource_id=e.id)
            ORDER BY e.id
            """, (r,n) -> new SchedulingStrategy.Employee(r.getLong(1),r.getString(2),LocalTime.parse(r.getString(3)),LocalTime.parse(r.getString(4)),calendar.breaks(r.getString(3),r.getString(4))));
        var machines = store.jdbc.query("""
            SELECT m.id,m.skill FROM machines m WHERE m.active=1 AND NOT EXISTS
            (SELECT 1 FROM resource_disruptions d WHERE d.kind='MACHINE' AND d.resource_id=m.id) ORDER BY m.id
            """, (r,n) -> new SchedulingStrategy.Machine(r.getLong(1),r.getString(2)));
        var bookings = store.jdbc.query("""
            SELECT employee_id,machine_id,scheduled_start,scheduled_end,status FROM assignments
            WHERE status IN ('ASSIGNED','IN_PROGRESS','PAUSED')
            """, (r,n) -> new SchedulingStrategy.Booking(r.getLong(1),r.getLong(2),
                List.of("IN_PROGRESS","PAUSED").contains(r.getString(5)) ? request.start() : r.getTimestamp(3).toLocalDateTime(),
                List.of("IN_PROGRESS","PAUSED").contains(r.getString(5)) ? request.end() : r.getTimestamp(4).toLocalDateTime()));
        state(version == store.lock.version(), "Factory data changed while reading the snapshot. Try again.");
        var result = new GreedyScheduler().schedule(new SchedulingStrategy.Input(request.start(), request.end(), jobs, employees, machines, bookings, time.zoneId(), calendar.holidays()));
        state(version == store.lock.version(), "Factory data changed during calculation. Try again.");
        var draft = new Draft(UUID.randomUUID().toString(), version, username, request, result);
        synchronized (drafts) {
            if (drafts.size() >= 256) drafts.remove(drafts.keySet().iterator().next());
            drafts.put(draft.id(), draft);
        }
        return draft;
    }

    @Transactional
    public void publish(String username, String id) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        Draft draft;
        synchronized (drafts) { draft = drafts.get(id); }
        state(draft != null && draft.owner().equals(username), "Proposal not found; generate a new proposal.");
        state(store.lock.version() == draft.version(), "This proposal is stale; generate a new proposal.");
        state(!draft.result().limitReached(), "The calculation stopped at its limit; narrow the planning scope before publishing.");
        state(!draft.result().assignments().isEmpty(), "The proposal contains no assignments to publish.");
        for (var p : draft.result().assignments()) {
            state(store.jdbc.queryForObject("""
                SELECT COUNT(*) FROM factory_plans p JOIN work_orders w ON w.code=p.work_order
                WHERE p.status='PUBLISHED' AND w.material_ready=1 AND p.work_order=? AND NOT EXISTS
                (SELECT 1 FROM assignments a WHERE a.work_order=w.code AND a.status NOT IN ('CANCELLED','REPLACED'))
                """, Integer.class, p.workOrder()) == 1, "Work is no longer ready to schedule.");
            assignments.create(new AssignmentRequest(p.workOrder(), p.employeeId(), p.machineId(), p.start(), p.end()), username);
        }
        store.audit(username, "SCHEDULE_PUBLISHED", "Schedule proposal", "Published " + draft.result().assignments().size() + " assignments from version " + draft.version());
    }
}
