package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryStore.*;
import static com.forgeflow.factory.FactoryRecords.Job;

@Service
class RepairProposalService {
    record Request(String kind, Long resourceId, LocalDateTime delayedUntil, LocalDateTime start, LocalDateTime end, String reason) {}
    record Draft(String id, long version, String owner, Request input, List<Job> affected, List<Job> protectedJobs,
                 SchedulingStrategy.Result result, long moved, int unscheduled) {}
    private final FactoryStore store;
    private final AssignmentService assignments;
    private final FactoryTime time;
    private final FactoryCalendar calendar;
    private final Map<String,Draft> drafts = new LinkedHashMap<>();
    RepairProposalService(FactoryStore store, AssignmentService assignments, FactoryTime time, FactoryCalendar calendar) { this.store=store; this.assignments=assignments; this.time=time; this.calendar=calendar; }

    Draft preview(String username, Request req) {
        return calculate(username, req, false);
    }
    Draft scenario(String username, Request req) {
        return calculate(username, req, true);
    }
    private Draft calculate(String username, Request req, boolean scenario) {
        var actor=store.access.actor(username); actor.require(actor.cutting() || (scenario && actor.executive()));
        if (req == null || req.resourceId() == null || req.start() == null || req.end() == null
            || req.kind() == null || !List.of("EMPLOYEE","MACHINE","DELAY").contains(req.kind())) throw new IllegalArgumentException("Choose a disruption, resource and planning window.");
        String reason = text(req.reason(), 250, "a repair reason");
        long version=store.lock.version();
        var rows=store.jdbc.query("""
            SELECT a.id,a.work_order,a.employee_id,a.machine_id,a.scheduled_start,a.scheduled_end,a.status
            FROM assignments a JOIN factory_plans p ON p.work_order=a.work_order
            JOIN employees e ON e.id=a.employee_id WHERE p.status='PUBLISHED' AND e.department='Cutting'
            AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED') ORDER BY a.scheduled_start,a.id
            """, (r,n)->new Job(r.getLong(1),r.getString(2),r.getLong(3),r.getLong(4),r.getTimestamp(5).toLocalDateTime(),r.getTimestamp(6).toLocalDateTime(),r.getString(7)));
        Job delayed = null;
        if (req.kind().equals("DELAY")) {
            delayed=rows.stream().filter(j->j.id()==req.resourceId()).findFirst().orElseThrow(()->new IllegalArgumentException("Choose an active cutting assignment to delay."));
            if (!delayed.status().equals("ASSIGNED")) throw new IllegalArgumentException("Started or paused work cannot be silently delayed or reassigned.");
            if (req.delayedUntil()==null || req.delayedUntil().isBefore(delayed.scheduledStart()) || req.delayedUntil().getNano()!=0)
                throw new IllegalArgumentException("Enter a whole-second delayed start no earlier than the existing start.");
        } else {
            String sql=req.kind().equals("EMPLOYEE") ? "SELECT COUNT(*) FROM employees WHERE id=? AND department='Cutting'" : "SELECT COUNT(*) FROM machines WHERE id=? AND skill='CUTTING'";
            if (store.jdbc.queryForObject(sql,Integer.class,req.resourceId()) != 1) throw new IllegalArgumentException("Choose an existing cutting resource.");
        }
        final Job target=delayed;
        var affected=new ArrayList<Job>(); var protectedJobs=new ArrayList<Job>();
        for (var j:rows) {
            boolean matches = switch(req.kind()) {
                case "EMPLOYEE" -> j.employeeId()==req.resourceId();
                case "MACHINE" -> j.machineId()==req.resourceId();
                default -> (j.employeeId()==target.employeeId() || j.machineId()==target.machineId()) && !j.scheduledStart().isBefore(target.scheduledStart());
            };
            if (matches && time.instant(j.scheduledStart()).isBefore(time.instant(req.end())) && time.instant(j.scheduledEnd()).isAfter(time.instant(req.start()))) {
                if (j.status().equals("ASSIGNED")) affected.add(j); else protectedJobs.add(j);
            }
        }
        var affectedIds=affected.stream().map(Job::id).collect(Collectors.toSet());
        var employees=store.jdbc.query("""
            SELECT e.id,e.skill,e.shift_start,e.shift_end FROM employees e WHERE e.department='Cutting'
            AND NOT EXISTS (SELECT 1 FROM resource_disruptions d WHERE d.kind='EMPLOYEE' AND d.resource_id=e.id) ORDER BY e.id
            """,(r,n)->new SchedulingStrategy.Employee(r.getLong(1),r.getString(2),LocalTime.parse(r.getString(3)),LocalTime.parse(r.getString(4)),calendar.breaks(r.getString(3),r.getString(4))));
        var machines=store.jdbc.query("""
            SELECT m.id,m.skill FROM machines m WHERE m.active=1 AND NOT EXISTS
            (SELECT 1 FROM resource_disruptions d WHERE d.kind='MACHINE' AND d.resource_id=m.id) ORDER BY m.id
            """,(r,n)->new SchedulingStrategy.Machine(r.getLong(1),r.getString(2)));
        if (req.kind().equals("EMPLOYEE")) employees=employees.stream().filter(e->e.id()!=req.resourceId()).toList();
        if (req.kind().equals("MACHINE")) machines=machines.stream().filter(m->m.id()!=req.resourceId()).toList();
        var bookings=store.jdbc.query("SELECT id,employee_id,machine_id,scheduled_start,scheduled_end,status FROM assignments WHERE status IN ('ASSIGNED','IN_PROGRESS','PAUSED')",
            (r,n)->new Object[]{r.getLong(1),r.getLong(2),r.getLong(3),r.getTimestamp(4).toLocalDateTime(),r.getTimestamp(5).toLocalDateTime(),r.getString(6)}).stream()
            .filter(r->!affectedIds.contains((Long)r[0])).map(r->new SchedulingStrategy.Booking((Long)r[1],(Long)r[2],
                List.of("IN_PROGRESS","PAUSED").contains(r[5]) ? req.start() : (LocalDateTime)r[3],
                List.of("IN_PROGRESS","PAUSED").contains(r[5]) ? req.end() : (LocalDateTime)r[4])).toList();
        state(version==store.lock.version(),"Factory data changed while reading the snapshot. Try again.");
        var jobs=affected.stream().map(j->new SchedulingStrategy.Job(j.workOrder(),"CUTTING",Duration.between(time.instant(j.scheduledStart()),time.instant(j.scheduledEnd())).getSeconds())).toList();
        LocalDateTime start=req.kind().equals("DELAY") && req.delayedUntil().isAfter(req.start()) ? req.delayedUntil() : req.start();
        var result=new GreedyScheduler().schedule(new SchedulingStrategy.Input(start,req.end(),jobs,employees,machines,bookings,time.zoneId(),calendar.holidays()));
        state(version==store.lock.version(),"Factory data changed during calculation. Try again.");
        long moved=result.assignments().stream().filter(p->affected.stream().anyMatch(j->j.workOrder().equals(p.workOrder())
            && (j.employeeId()!=p.employeeId() || j.machineId()!=p.machineId() || !j.scheduledStart().equals(p.start()) || !j.scheduledEnd().equals(p.end())))).count();
        var draft=new Draft(scenario ? null : UUID.randomUUID().toString(),version,username,new Request(req.kind(),req.resourceId(),req.delayedUntil(),req.start(),req.end(),reason),List.copyOf(affected),List.copyOf(protectedJobs),result,moved,result.unscheduled().size());
        if (!scenario) synchronized(drafts) { if(drafts.size()>=256) drafts.remove(drafts.keySet().iterator().next()); drafts.put(draft.id(),draft); }
        return draft;
    }
    @Transactional
    public void publish(String username,String id) {
        store.lock.lockFactory(); var actor=store.access.actor(username); actor.require(actor.cutting());
        Draft draft; synchronized(drafts) { draft=drafts.get(id); }
        state(draft!=null && draft.owner().equals(username),"Repair proposal not found; preview it again.");
        state(store.lock.version()==draft.version(),"This repair proposal is stale; preview it again.");
        state(draft.unscheduled()==0,"Repair leaves jobs unscheduled; expand the window or restore a resource.");
        state(draft.moved()>0,"Repair contains no changes to publish.");
        var changes=draft.result().assignments().stream().filter(p->draft.affected().stream().anyMatch(j->j.workOrder().equals(p.workOrder())
            && (j.employeeId()!=p.employeeId() || j.machineId()!=p.machineId() || !j.scheduledStart().equals(p.start()) || !j.scheduledEnd().equals(p.end())))).toList();
        Set<String> changed=changes.stream().map(SchedulingStrategy.Placement::workOrder).collect(Collectors.toSet());
        for(var j:draft.affected()) if(changed.contains(j.workOrder())) {
            state(store.jdbc.queryForObject("SELECT COUNT(*) FROM factory_plans p JOIN work_orders w ON w.code=p.work_order WHERE p.status='PUBLISHED' AND w.material_ready=1 AND p.work_order=?", Integer.class, j.workOrder()) == 1,
                "Work is no longer ready for repair.");
            state(store.jdbc.update("UPDATE assignments SET status='REPLACED' WHERE id=? AND status='ASSIGNED'",j.id())==1,"A job has started or changed; preview again.");
            store.jdbc.update("INSERT INTO assignment_audit (assignment_id,work_order,actor,action,recorded_at) VALUES (?,?,?,'REASSIGNED',?)",j.id(),j.workOrder(),username,store.now());
        }
        for(var p:changes) {
            var replacement = assignments.create(new AssignmentRequest(p.workOrder(),p.employeeId(),p.machineId(),p.start(),p.end()),username);
            var original = draft.affected().stream().filter(j -> j.workOrder().equals(p.workOrder())).findFirst().orElseThrow();
            store.audit(username,"REPAIR_REPLACEMENT","Assignment " + original.id(),
                "Replacement " + replacement.id() + ". " + draft.input().reason());
        }
        store.audit(username,"SCHEDULE_REPAIR","Schedule repair",draft.input().kind()+" "+draft.input().resourceId()+": "+draft.input().reason()+"; moved "+draft.moved());
    }
}
