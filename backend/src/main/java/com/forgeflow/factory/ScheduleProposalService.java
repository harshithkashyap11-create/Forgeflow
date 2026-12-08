package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import java.time.LocalDateTime;
import java.util.List;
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
    private final ScheduleReviews reviews;
    ScheduleProposalService(FactoryStore store, AssignmentService assignments, FactoryTime time, FactoryCalendar calendar, ScheduleReviews reviews) { this.reviews=reviews; this.store=store; this.assignments=assignments; this.time=time; this.calendar=calendar; }

    Draft generate(String username, Request request) {
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        if (request == null || request.start() == null || request.end() == null || request.durationSeconds() < 0 || request.durationSeconds() > 86400)
            throw new IllegalArgumentException("Choose a planning window and a duration of up to 86400 seconds.");
        long version = store.lock.version();
        long duration = request.durationSeconds() == 0
            ? store.profile.operatingContext().defaultOperationMinutes() * 60L : request.durationSeconds();
        var jobs = store.jdbc.query("""
            SELECT w.code,w.required_skill FROM work_orders w JOIN factory_plans p ON p.work_order=w.code
            WHERE p.status='PUBLISHED' AND w.material_ready=1 AND NOT EXISTS
            (SELECT 1 FROM assignments a WHERE a.work_order=w.code AND a.status NOT IN ('CANCELLED','REPLACED')) ORDER BY w.code
            """, (r,n) -> new SchedulingStrategy.Job(r.getString(1),r.getString(2),duration));
        var employees = store.cuttingEmployees(calendar, request.start(), request.end());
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
        reviews.save(draft.id(),"SCHEDULE",username,version,draft);
        return draft;
    }

    java.util.List<java.util.Map<String,Object>> saved(String user) { return reviews.list(user,"SCHEDULE"); }

    Draft saved(String user,String id) {
        var draft=reviews.read(user,id,"SCHEDULE",Draft.class,false);
        state(draft!=null,"Scheduling review was not found.");
        return draft;
    }

    @Transactional
    public void publish(String username, String id) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        Draft draft=reviews.read(username,id,"SCHEDULE",Draft.class,true);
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
        reviews.publish(id);
        store.audit(username, "SCHEDULE_PUBLISHED", "Schedule proposal", "Published " + draft.result().assignments().size() + " assignments from version " + draft.version());
    }
}
