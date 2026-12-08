package com.forgeflow.factory;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class ShopFloorReports {
    record Progress(String operationReference, int completedUnits, String observations) {}
    record Issue(String operationReference, String category, String notes) {}
    record Report(int expectedUnits, int reportedUnits, boolean reviewed, boolean canReview,
                  List<Map<String,Object>> progress, List<Map<String,Object>> issues) {}

    private final FactoryStore store;
    private final RoutedProduction routed;

    ShopFloorReports(FactoryStore store,RoutedProduction routed) {
        this.store=store;
        this.routed=routed;
    }

    Report view(String user,long id) {
        var job=store.job(id);
        var actor=store.access.actor(user);
        boolean supervisor=actor.manager() || (actor.cutting() && "CUTTING".equals(job.skill()));
        actor.require(job.employeeId()==actor.employeeId() || supervisor);
        var progress=store.jdbc.queryForList("""
            SELECT operation_reference,completed_units,observations,actor,recorded_at FROM job_progress_reports
            WHERE assignment_id=? ORDER BY completed_units DESC
            """,id);
        var issues=store.jdbc.queryForList("""
            SELECT id,category,notes,reporter,reported_at,resolved_by,resolution,resolved_at
            FROM job_issues WHERE assignment_id=? ORDER BY id DESC
            """,id);
        boolean reviewed=store.jdbc.queryForObject("SELECT COUNT(*) FROM job_reviews WHERE assignment_id=?",Integer.class,id)>0;
        return new Report(expected(job),reported(id),reviewed,supervisor,progress,issues);
    }

    @Transactional
    public Report progress(String user,long id,Progress input) {
        String reference=text(input.operationReference(),70,"a progress operation reference");
        String notes=input.observations()==null || input.observations().isBlank() ? null : text(input.observations(),250,"observations");
        store.lock.lockFactory();
        var job=owned(user,id);
        var replay=store.jdbc.queryForList("""
            SELECT assignment_id,completed_units,observations FROM job_progress_reports WHERE operation_reference=?
            """,reference);
        if (!replay.isEmpty()) {
            var first=replay.getFirst();
            state(((Number)first.get("ASSIGNMENT_ID")).longValue()==id &&
                ((Number)first.get("COMPLETED_UNITS")).intValue()==input.completedUnits() &&
                java.util.Objects.equals(first.get("OBSERVATIONS"),notes),"This progress reference already has a different report.");
            return view(user,id);
        }
        state(job.status().equals("IN_PROGRESS"),"Start or resume the job before recording progress.");
        state(input.completedUnits()>reported(id) && input.completedUnits()<=expected(job),
            "Cumulative quantity must increase and stay within the assignment's authorised total.");
        store.jdbc.update("""
            INSERT INTO job_progress_reports (operation_reference,assignment_id,completed_units,observations,actor,recorded_at)
            VALUES (?,?,?,?,?,?)
            """,reference,id,input.completedUnits(),notes,user,store.now());
        audit(user,"JOB_PROGRESS_RECORDED",id,Integer.toString(input.completedUnits()));
        return view(user,id);
    }

    @Transactional
    public Report issue(String user,long id,Issue input) {
        String reference=text(input.operationReference(),70,"an issue operation reference");
        String notes=text(input.notes(),250,"issue notes");
        if (input.category()==null || !List.of("MACHINE","MATERIAL","DURATION","QUALITY","OTHER").contains(input.category()))
            throw new IllegalArgumentException("Choose an issue category.");
        store.lock.lockFactory();
        var job=owned(user,id);
        var replay=store.jdbc.queryForList("SELECT assignment_id,category,notes FROM job_issues WHERE operation_reference=?",reference);
        if (!replay.isEmpty()) {
            var first=replay.getFirst();
            state(((Number)first.get("ASSIGNMENT_ID")).longValue()==id && first.get("CATEGORY").equals(input.category()) &&
                first.get("NOTES").equals(notes),"This issue reference already has a different report.");
            return view(user,id);
        }
        state(List.of("ASSIGNED","IN_PROGRESS","PAUSED").contains(job.status()),"Choose active work when reporting an issue.");
        store.jdbc.update("""
            INSERT INTO job_issues (operation_reference,assignment_id,category,notes,reporter,reported_at) VALUES (?,?,?,?,?,?)
            """,reference,id,input.category(),notes,user,store.now());
        audit(user,"JOB_ISSUE_REPORTED",id,input.category());
        return view(user,id);
    }

    @Transactional
    public Report resolve(String user,long id,long issue,Reason input) {
        String reason=text(input.reason(),250,"a resolution");
        store.lock.lockFactory();
        requireSupervisor(user,store.job(id));
        state(store.jdbc.update("""
            UPDATE job_issues SET resolved_by=?,resolution=?,resolved_at=? WHERE id=? AND assignment_id=? AND resolved_at IS NULL
            """,user,reason,store.now(),issue,id)==1,"Choose an unresolved issue for this assignment.");
        audit(user,"JOB_ISSUE_RESOLVED",id,reason);
        return view(user,id);
    }

    @Transactional
    public Report review(String user,long id,Reason input) {
        String notes=text(input.reason(),250,"supervisory review notes");
        store.lock.lockFactory();
        var job=store.job(id);
        requireSupervisor(user,job);
        state(job.status().equals("COMPLETED"),"Finish the job before reviewing it.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM job_reviews WHERE assignment_id=?",Integer.class,id)==0,
            "This assignment has already been reviewed.");
        store.jdbc.update("INSERT INTO job_reviews (assignment_id,reviewer,notes,reviewed_at) VALUES (?,?,?,?)",
            id,user,notes,store.now());
        audit(user,"JOB_REVIEWED",id,notes);
        return view(user,id);
    }

    void requireCompletedQuantity(Job job) {
        if (job.operation()!=null && !"CUTTING".equals(job.skill()))
            state(reported(job.id())==expected(job),"Record the full completed operation quantity before finishing work.");
    }

    private int reported(long id) {
        return store.jdbc.queryForObject("SELECT COALESCE(MAX(completed_units),0) FROM job_progress_reports WHERE assignment_id=?",
            Integer.class,id);
    }

    private Job owned(String user,long id) {
        var job=store.job(id);
        var actor=store.access.actor(user);
        actor.require(actor.employeeId()==job.employeeId());
        return job;
    }

    private int expected(Job job) {
        var context=routed.context(job.workOrder());
        if (context!=null) return store.order(context.order()).quantity();
        return store.jdbc.queryForObject("""
            SELECT COALESCE(SUM(o.quantity),0) FROM factory_plans p JOIN plan_orders po ON po.plan_id=p.id
            JOIN factory_orders o ON o.id=po.order_id WHERE p.work_order=?
            """,Integer.class,job.workOrder());
    }

    private void requireSupervisor(String user,Job job) {
        var actor=store.access.actor(user);
        actor.require(actor.manager() || (actor.cutting() && "CUTTING".equals(job.skill())));
    }

    private void audit(String user,String type,long assignment,String detail) {
        store.audit(user,type,"Assignment "+assignment,detail);
        store.lock.incrementVersion();
    }
}
