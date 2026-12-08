package com.forgeflow.factory;

import com.forgeflow.assignments.AssignmentRequest;
import com.forgeflow.assignments.AssignmentService;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class ProductionService {
    private final FactoryStore store;
    private final AssignmentService assignments;
    private final InventoryPlanningService inventory;
    private final RoutedProduction routed;
    private final ShopFloorReports reports;

    ProductionService(FactoryStore store, AssignmentService assignments, InventoryPlanningService inventory, RoutedProduction routed, ShopFloorReports reports) {
        this.reports = reports;
        this.routed = routed;
        this.store = store;
        this.assignments = assignments;
        this.inventory = inventory;
    }

    private AssignmentRequest request(String code, Schedule schedule) {
        if (schedule == null) throw new IllegalArgumentException("Enter an employee, machine and time slot.");
        return new AssignmentRequest(code, schedule.employeeId(), schedule.machineId(), schedule.start(), schedule.end());
    }

    @Transactional
    public Job assign(String username, long planId, Schedule schedule) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        var plan = store.header(planId);
        state("PUBLISHED".equals(plan.status()), "Publish the plan before assigning work.");
        return store.job(assignments.create(request(plan.workOrder(), schedule), username).id());
    }

    @Transactional
    public Job reassign(String username, long id, Reassignment input) {
        String reason = text(input.reason(), 250, "a reassignment reason");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting() && (!input.priorityOverride() || actor.manager()));
        var previous = store.job(id);
        state("ASSIGNED".equals(previous.status()), "Only unstarted work can be reassigned.");
        if (routed.context(previous.workOrder()) == null) requireCuttingEmployee(previous.employeeId());
        else actor.require(actor.manager());
        store.jdbc.update("UPDATE assignments SET status='REPLACED' WHERE id=?", id);
        var replacement = assignments.create(request(previous.workOrder(), input.schedule()), username);
        assignmentAudit(previous, username, input.priorityOverride() ? "PRIORITY_OVERRIDE" : "REASSIGNED");
        store.audit(username, input.priorityOverride() ? "PRIORITY_OVERRIDE" : "JOB_REASSIGNED",
            "Assignment " + id, "Replacement " + replacement.id() + ". " + reason);
        return store.job(replacement.id());
    }

    @Transactional
    public void disrupt(String username, Disruption input) {
        String reason = text(input.reason(), 250, "a disruption or resolution reason");
        if (!"EMPLOYEE".equals(input.kind()) && !"MACHINE".equals(input.kind())) {
            throw new IllegalArgumentException("Select employee or machine.");
        }
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.cutting());
        if ("EMPLOYEE".equals(input.kind())) {
            if (!actor.manager()) requireCuttingEmployee(input.resourceId());
            else state(store.jdbc.queryForObject("SELECT COUNT(*) FROM employees WHERE id=?", Integer.class,input.resourceId())==1,
                "Choose an existing employee.");
        } else {
            state(store.jdbc.queryForObject("SELECT COUNT(*) FROM machines m WHERE m.id=? AND (?=1 OR EXISTS (SELECT 1 FROM factory_machine_capabilities c WHERE c.machine_id=m.id AND c.skill_code='CUTTING'))",
                Integer.class, input.resourceId(), actor.manager()?1:0) == 1, "Choose an existing machine within your planning scope.");
        }
        int count = store.jdbc.queryForObject("SELECT COUNT(*) FROM resource_disruptions WHERE kind=? AND resource_id=?",
            Integer.class, input.kind(), input.resourceId());
        if (input.resolved()) {
            state(count == 1, "There is no open disruption for this resource.");
            store.jdbc.update("DELETE FROM resource_disruptions WHERE kind=? AND resource_id=?", input.kind(), input.resourceId());
        } else {
            state(count == 0, "This resource already has an open disruption.");
            store.jdbc.update("INSERT INTO resource_disruptions VALUES (?,?,?)", input.kind(), input.resourceId(), reason);
        }
        store.audit(username, input.resolved() ? "DISRUPTION_RESOLVED" : "DISRUPTION_REPORTED",
            input.kind() + " " + input.resourceId(), reason);
        store.lock.incrementVersion();
    }

    @Transactional
    public Job transition(String username, long id, String action) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        var job = store.job(id);
        actor.require(actor.employeeId() == job.employeeId());
        var context = routed.context(job.workOrder());
        state(context != null || store.jdbc.queryForObject("SELECT COUNT(*) FROM factory_plans WHERE work_order=?",
            Integer.class, job.workOrder()) == 1, "This assignment predates the production workflow.");
        long now = store.nowInstant().getEpochSecond();
        String next = switch (action) {
            case "start" -> {
                state("ASSIGNED".equals(job.status()), "Only an assigned job can start.");
                validateActiveResources(job);
                if (context != null) routed.requireReady(context, job.workOrder());
                store.jdbc.update("INSERT INTO production_runs (assignment_id,active_epoch,rate_revision) VALUES (?,?,?)", id, now, store.profile.currentRevision());
                yield "IN_PROGRESS";
            }
            case "pause" -> {
                state("IN_PROGRESS".equals(job.status()), "Only an in-progress job can be paused.");
                stopClock(id, now);
                yield "PAUSED";
            }
            case "resume" -> {
                state("PAUSED".equals(job.status()), "Only paused work can resume.");
                validateActiveResources(job);
                store.jdbc.update("UPDATE production_runs SET active_epoch=? WHERE assignment_id=?", now, id);
                yield "IN_PROGRESS";
            }
            case "complete" -> {
                state("IN_PROGRESS".equals(job.status()), "Resume or start the job before completing it.");
                validateActiveResources(job);
                reports.requireCompletedQuantity(job);
                stopClock(id, now);
                if (context == null) inventory.consume(username, job.workOrder());
                yield "COMPLETED";
            }
            default -> throw new IllegalArgumentException("Choose start, pause, resume or complete.");
        };
        store.jdbc.update("UPDATE assignments SET status=? WHERE id=?", next, id);
        if (context != null && next.equals("COMPLETED")) routed.completed(username, context, job.workOrder());
        assignmentAudit(job, username, next);
        store.audit(username, "JOB_" + next, "Assignment " + id, job.workOrder());
        store.lock.incrementVersion();
        return store.job(id);
    }

    List<Job> jobs(String username) {
        var actor = store.access.actor(username);
        return store.jdbc.query("""
            SELECT a.id,a.work_order,a.employee_id,a.machine_id,a.scheduled_start,a.scheduled_end,a.status,jj.operation_code,w.required_skill
            FROM assignments a JOIN employees e ON e.id=a.employee_id JOIN work_orders w ON w.code=a.work_order
            LEFT JOIN routed_jobs jj ON jj.work_order=a.work_order
            WHERE (EXISTS (SELECT 1 FROM factory_plans p WHERE p.work_order=a.work_order)
                   OR EXISTS (SELECT 1 FROM routed_jobs j WHERE j.work_order=a.work_order))
            AND (a.employee_id=? OR ?=1 OR (?=1 AND e.department='Cutting')) ORDER BY a.id DESC
            """, (r, n) -> new Job(r.getLong(1), r.getString(2), r.getLong(3), r.getLong(4),
                r.getTimestamp(5).toLocalDateTime(), r.getTimestamp(6).toLocalDateTime(), r.getString(7), r.getString(8), r.getString(9)),
            actor.employeeId(), actor.manager() ? 1 : 0, actor.cutting() ? 1 : 0);
    }

    List<Instruction> instructions(String username, long id) {
        var actor = store.access.actor(username);
        var job = store.job(id);
        var routedJob = routed.context(job.workOrder());
        actor.require(actor.employeeId() == job.employeeId() || actor.manager() ||
            (actor.cutting() && (routedJob == null || routedJob.skill().equals("CUTTING"))));
        state(!List.of("CANCELLED", "REPLACED").contains(job.status()), "This assignment was cancelled or replaced.");
        if (routedJob != null) return routedJob.skill().equals("CUTTING") ? routed.instructions(routedJob) : List.of();
        return store.jdbc.query("""
            SELECT c.stock_id,c.order_id,c.quantity,o.length_mm,o.material,p.kerf_mm
            FROM factory_plans p JOIN plan_cuts c ON c.plan_id=p.id
            JOIN factory_orders o ON o.id=c.order_id
            WHERE p.work_order=? ORDER BY c.stock_id,c.order_id
            """, (r, n) -> new Instruction(r.getLong(1), r.getLong(2), r.getInt(3), r.getInt(4),
                r.getString(5), r.getInt(6)), job.workOrder());
    }

    RoutedProduction.MaterialWork materialWork(String user, long id) {
        var job = store.job(id);
        var actor = store.access.actor(user);
        actor.require(actor.employeeId() == job.employeeId() || actor.manager());
        var context = routed.context(job.workOrder());
        state(context != null && context.skill().equals("CUTTING"), "This is not a routed cutting job.");
        return routed.materialWork(context);
    }

    @Transactional
    public RoutedProduction.Measurement measure(String user,long id,long stockId,RoutedProduction.Measurement input) {
        store.lock.lockFactory();
        var job = store.job(id);
        var actor = store.access.actor(user);
        actor.require(actor.employeeId() == job.employeeId());
        var context = routed.context(job.workOrder());
        state(context != null && "IN_PROGRESS".equals(job.status()), "Start this cutting job before measuring output.");
        return routed.recordMeasurement(user,context,stockId,input);
    }

    private void requireCuttingEmployee(long employeeId) {
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM employees WHERE id=? AND department='Cutting'",
            Integer.class, employeeId) == 1, "Choose an employee in the Cutting department.");
    }

    private void validateActiveResources(Job job) {
        var disruptions = store.jdbc.queryForList("""
            SELECT reason FROM resource_disruptions WHERE (kind='EMPLOYEE' AND resource_id=?)
            OR (kind='MACHINE' AND resource_id=?)
            """, String.class, job.employeeId(), job.machineId());
        state(disruptions.isEmpty(), "Resolve the resource disruption before continuing: " + String.join("; ", disruptions));
        state(store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM assignments WHERE id<>? AND status IN ('IN_PROGRESS','PAUSED')
            AND (employee_id=? OR machine_id=?)
            """, Integer.class, job.id(), job.employeeId(), job.machineId()) == 0,
            "The employee or machine already has started or paused work.");
    }

    private void stopClock(long id, long now) {
        Long start = store.jdbc.queryForObject("SELECT active_epoch FROM production_runs WHERE assignment_id=?", Long.class, id);
        state(start != null && now >= start, "The production clock requires operator review.");
        store.jdbc.update("UPDATE production_runs SET active_seconds=active_seconds+?,active_epoch=NULL WHERE assignment_id=?", now - start, id);
    }

    private void assignmentAudit(Job job, String username, String action) {
        store.jdbc.update("INSERT INTO assignment_audit (assignment_id,work_order,actor,action,recorded_at) VALUES (?,?,?,?,?)",
            job.id(), job.workOrder(), username, action, store.now());
    }
}
