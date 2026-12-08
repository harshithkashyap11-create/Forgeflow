package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import com.forgeflow.factorytime.FactoryTime;
import com.forgeflow.factorytime.FactoryCalendar;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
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
    record Request(String kind, Long resourceId, LocalDateTime delayedUntil, LocalDateTime start, LocalDateTime end,
                   String reason, Integer extraMinutes) {
        Request(String kind, Long resourceId, LocalDateTime delayedUntil, LocalDateTime start, LocalDateTime end, String reason) {
            this(kind,resourceId,delayedUntil,start,end,reason,null);
        }
    }
    record Draft(String id, long version, String owner, Request input, List<Job> affected, List<Job> protectedJobs,
                 SchedulingStrategy.Result result, long moved, int unscheduled) {}
    private final FactoryStore store;
    private final AssignmentService assignments;
    private final FactoryTime time;
    private final FactoryCalendar calendar;
    private final ScheduleReviews reviews;
    RepairProposalService(FactoryStore store, AssignmentService assignments, FactoryTime time, FactoryCalendar calendar, ScheduleReviews reviews) { this.reviews=reviews; this.store=store; this.assignments=assignments; this.time=time; this.calendar=calendar; }

    Draft preview(String username, Request req) {
        return calculate(username, req, false);
    }
    Draft scenario(String username, Request req) {
        return calculate(username, req, true);
    }
    private Draft calculate(String username, Request req, boolean scenario) {
        var actor=store.access.actor(username); actor.require(actor.cutting() || (scenario && actor.executive()));
        if (req == null || req.resourceId() == null || req.start() == null || req.end() == null
            || req.kind() == null || !List.of("EMPLOYEE","MACHINE","DELAY","MATERIAL","DURATION").contains(req.kind())) throw new IllegalArgumentException("Choose a disruption, resource and planning window.");
        String reason = text(req.reason(), 250, "a repair reason");
        var from=time.instant(req.start());
        var until=time.instant(req.end());
        if (!from.isBefore(until) || Duration.between(from,until).compareTo(Duration.ofDays(7))>0)
            throw new IllegalArgumentException("Choose a planning window of up to seven days.");
        boolean acrossDepartments=actor.manager() || actor.executive();
        long version=store.lock.version();
        var rows=store.jdbc.query("""
            SELECT a.id,a.work_order,a.employee_id,a.machine_id,a.scheduled_start,a.scheduled_end,a.status,j.operation_code,w.required_skill
            FROM assignments a JOIN employees e ON e.id=a.employee_id JOIN work_orders w ON w.code=a.work_order
            LEFT JOIN routed_jobs j ON j.work_order=a.work_order LEFT JOIN factory_plans p ON p.work_order=a.work_order
            WHERE (p.status='PUBLISHED' AND e.department='Cutting' OR (?=1 AND j.work_order IS NOT NULL))
            AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED') ORDER BY a.start_epoch,a.id
            """, (r,n)->new Job(r.getLong(1),r.getString(2),r.getLong(3),r.getLong(4),r.getObject(5,LocalDateTime.class),
                r.getObject(6,LocalDateTime.class),r.getString(7),r.getString(8),r.getString(9)),acrossDepartments?1:0);
        Map<String,Long> orderByWork=new HashMap<>();
        store.jdbc.query("SELECT work_order,order_id FROM routed_jobs",r->{ orderByWork.put(r.getString(1),r.getLong(2)); });
        Job target = null;
        if (List.of("DELAY","DURATION").contains(req.kind())) {
            target=rows.stream().filter(j->j.id()==req.resourceId()).findFirst().orElseThrow(()->new IllegalArgumentException("Choose an active assignment."));
            if (!target.status().equals("ASSIGNED")) throw new IllegalArgumentException("Started or paused work cannot be silently delayed or reassigned.");
        }
        if ("DURATION".equals(req.kind()) && (req.extraMinutes()==null || req.extraMinutes()<1 || req.extraMinutes()>1440))
            throw new IllegalArgumentException("Enter a duration increase of 1–1440 minutes.");
        if ("DELAY".equals(req.kind()) && (req.delayedUntil()==null || req.delayedUntil().isBefore(target.scheduledStart())))
            throw new IllegalArgumentException("Enter a delayed start no earlier than the original start.");
        if ("MATERIAL".equals(req.kind()) && (req.delayedUntil()==null || !orderByWork.containsValue(req.resourceId()) || !acrossDepartments))
            throw new IllegalArgumentException("Choose a routed order and its new material-ready date and time.");
        if (List.of("EMPLOYEE","MACHINE").contains(req.kind())) {
            String sql=req.kind().equals("EMPLOYEE") ? "SELECT COUNT(*) FROM employees WHERE id=? AND (?=1 OR department='Cutting')" :
                "SELECT COUNT(*) FROM machines WHERE id=? AND (?=1 OR skill='CUTTING')";
            if (store.jdbc.queryForObject(sql,Integer.class,req.resourceId(),acrossDepartments?1:0)!=1)
                throw new IllegalArgumentException("Choose an existing resource within your planning scope.");
        }
        var affected=new ArrayList<Job>();
        var protectedJobs=new ArrayList<Job>();
        for (var j:rows) {
            boolean matches=switch (req.kind()) {
                case "EMPLOYEE" -> j.employeeId()==req.resourceId();
                case "MACHINE" -> j.machineId()==req.resourceId();
                case "MATERIAL" -> req.resourceId().equals(orderByWork.get(j.workOrder()));
                case "DURATION" -> j.id()==req.resourceId();
                default -> (j.employeeId()==target.employeeId() || j.machineId()==target.machineId()) &&
                    !j.scheduledStart().isBefore(target.scheduledStart());
            };
            if (matches && time.instant(j.scheduledStart()).isBefore(until) && time.instant(j.scheduledEnd()).isAfter(from)) {
                if (j.status().equals("ASSIGNED")) affected.add(j); else protectedJobs.add(j);
            }
        }
        Map<String,List<String>> dependencies=new HashMap<>();
        store.jdbc.query("SELECT work_order,predecessor FROM routed_job_dependencies",r->{
            dependencies.computeIfAbsent(r.getString(1),ignored->new ArrayList<>()).add(r.getString(2));
        });
        var changedCodes=new java.util.HashSet<String>();
        affected.forEach(j->changedCodes.add(j.workOrder()));
        protectedJobs.forEach(j->changedCodes.add(j.workOrder()));
        boolean expanded;
        do {
            expanded=false;
            for (var j:rows) if (!changedCodes.contains(j.workOrder()) &&
                dependencies.getOrDefault(j.workOrder(),List.of()).stream().anyMatch(changedCodes::contains)) {
                changedCodes.add(j.workOrder());
                if (j.status().equals("ASSIGNED")) affected.add(j); else protectedJobs.add(j);
                expanded=true;
            }
        } while (expanded);
        var affectedIds=affected.stream().map(Job::id).collect(Collectors.toSet());
        var employees = store.planningEmployees(calendar, req.start(), req.end(),!acrossDepartments);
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
        LocalDateTime start=req.delayedUntil()!=null && req.delayedUntil().isAfter(req.start()) ? req.delayedUntil() : req.start();
        var result=repairJobs(req,start,affected,protectedJobs,rows,dependencies,orderByWork,employees,machines,bookings);
        state(version==store.lock.version(),"Factory data changed during calculation. Try again.");
        long moved=result.assignments().stream().filter(p->affected.stream().anyMatch(j->j.workOrder().equals(p.workOrder())
            && (j.employeeId()!=p.employeeId() || j.machineId()!=p.machineId() || !j.scheduledStart().equals(p.start()) || !j.scheduledEnd().equals(p.end())))).count();
        var draft=new Draft(scenario ? null : UUID.randomUUID().toString(),version,username,new Request(req.kind(),req.resourceId(),req.delayedUntil(),req.start(),req.end(),reason,req.extraMinutes()),List.copyOf(affected),List.copyOf(protectedJobs),result,moved,result.unscheduled().size());
        if (!scenario) reviews.save(draft.id(),"REPAIR",username,version,draft);
        return draft;
    }
    private SchedulingStrategy.Result repairJobs(Request req,LocalDateTime lower,List<Job> affected,List<Job> protectedJobs,
            List<Job> active,Map<String,List<String>> dependencies,Map<String,Long> orderByWork,List<SchedulingStrategy.Employee> employees,
            List<SchedulingStrategy.Machine> machines,List<SchedulingStrategy.Booking> existing) {
        if (affected.size()>200) throw new IllegalArgumentException("Narrow the repair window to at most 200 affected operations.");
        var proposed=new ArrayList<SchedulingStrategy.Placement>();
        var unresolved=new ArrayList<SchedulingStrategy.Unscheduled>();
        var bookings=new ArrayList<>(existing);
        Map<String,LocalDateTime> ends=new HashMap<>();
        Set<String> affectedCodes=affected.stream().map(Job::workOrder).collect(Collectors.toSet());
        Set<String> blocked=protectedJobs.stream().map(Job::workOrder).collect(Collectors.toSet());
        active.stream().filter(j->!affectedCodes.contains(j.workOrder())).forEach(j->{
            if (j.status().equals("ASSIGNED")) ends.put(j.workOrder(),j.scheduledEnd());
            else blocked.add(j.workOrder());
        });
        boolean limited=false;
        for (var job:affected.stream().sorted(java.util.Comparator.comparing(Job::scheduledStart)).toList()) {
            LocalDateTime start=lower;
            LocalDateTime end=req.end();
            var required=dependencies.getOrDefault(job.workOrder(),List.of());
            if (required.stream().anyMatch(code->blocked.contains(code)||(affectedCodes.contains(code)&&!ends.containsKey(code)))) {
                blocked.add(job.workOrder());
                unresolved.add(new SchedulingStrategy.Unscheduled(job.workOrder(),"A protected or unresolved predecessor prevents repair."));
                continue;
            }
            for (var code:required) if (ends.get(code)!=null && ends.get(code).isAfter(start)) start=ends.get(code);
            Long order=orderByWork.get(job.workOrder());
            if (order!=null) {
                var due=store.jdbc.queryForObject("SELECT delivery_date FROM product_order_specs WHERE order_id=?",
                    (r,n)->r.getDate(1).toLocalDate().plusDays(1).atStartOfDay(),order);
                if (due.isBefore(end)) end=due;
            }
            long duration=Duration.between(time.instant(job.scheduledStart()),time.instant(job.scheduledEnd())).getSeconds();
            if (req.kind().equals("DURATION") && job.id()==req.resourceId()) duration+=req.extraMinutes()*60L;
            if (!start.isBefore(end) || duration>86400) {
                blocked.add(job.workOrder());
                unresolved.add(new SchedulingStrategy.Unscheduled(job.workOrder(),"Duration or predecessors exceed the delivery window."));
                continue;
            }
            var result=new GreedyScheduler().schedule(new SchedulingStrategy.Input(start,end,
                List.of(new SchedulingStrategy.Job(job.workOrder(),job.skill(),duration)),employees,machines,bookings,time.zoneId(),calendar.holidays()));
            limited|=result.limitReached();
            if (result.assignments().isEmpty()) {
                unresolved.addAll(result.unscheduled());
                blocked.add(job.workOrder());
            } else {
                var placement=result.assignments().getFirst();
                proposed.add(placement);
                ends.put(job.workOrder(),placement.end());
                bookings.add(new SchedulingStrategy.Booking(placement.employeeId(),placement.machineId(),placement.start(),placement.end()));
            }
        }
        return new SchedulingStrategy.Result(List.copyOf(proposed),List.copyOf(unresolved),limited);
    }

    java.util.List<java.util.Map<String,Object>> saved(String user) { return reviews.list(user,"REPAIR"); }

    Draft saved(String user,String id) {
        var draft=reviews.read(user,id,"REPAIR",Draft.class,false);
        state(draft!=null,"Scheduling review was not found.");
        return draft;
    }

    @Transactional
    public void publish(String username,String id) {
        store.lock.lockFactory(); var actor=store.access.actor(username); actor.require(actor.cutting());
        Draft draft=reviews.read(username,id,"REPAIR",Draft.class,true);
        state(draft!=null && draft.owner().equals(username),"Repair proposal not found; preview it again.");
        state(store.lock.version()==draft.version(),"This repair proposal is stale; preview it again.");
        state(draft.unscheduled()==0,"Repair leaves jobs unscheduled; expand the window or restore a resource.");
        state(draft.moved()>0,"Repair contains no changes to publish.");
        var changes=draft.result().assignments().stream().filter(p->draft.affected().stream().anyMatch(j->j.workOrder().equals(p.workOrder())
            && (j.employeeId()!=p.employeeId() || j.machineId()!=p.machineId() || !j.scheduledStart().equals(p.start()) || !j.scheduledEnd().equals(p.end())))).toList();
        Set<String> changed=changes.stream().map(SchedulingStrategy.Placement::workOrder).collect(Collectors.toSet());
        for(var j:draft.affected()) if(changed.contains(j.workOrder())) {
            state(store.jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_orders w WHERE w.code=? AND w.material_ready=1 AND
                (EXISTS (SELECT 1 FROM factory_plans p WHERE p.work_order=w.code AND p.status='PUBLISHED')
                 OR EXISTS (SELECT 1 FROM routed_jobs r WHERE r.work_order=w.code))
                """, Integer.class, j.workOrder()) == 1,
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
        reviews.publish(id);
        store.audit(username,"SCHEDULE_REPAIR","Schedule repair",draft.input().kind()+" "+draft.input().resourceId()+": "+draft.input().reason()+"; moved "+draft.moved());
    }
}
