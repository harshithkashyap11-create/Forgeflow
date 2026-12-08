package com.forgeflow.factory;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryStore.*;
import static com.forgeflow.factory.FactoryRecords.*;

@Service
class Fulfilment {
    record CriterionInput(String label, String instruction) {}
    record Criterion(long id, String label, String instruction) {}
    record Review(long criteriaId, String kind, int accepted, int rejected, int rework, String defect, String notes) {}
    record Rework(int quantity, String reason) {}
    record Reservation(String reference, int quantity) {}
    record ShipmentAction(LocalDate deliveryDate, String reason) {}
    record Shipment(long id, String reference, int quantity, String status, LocalDate deliveryDate) {}
    record Summary(int ordered, int accepted, int rejected, int needsRework, int readyToReinspect, int uninspected,
                   int availableToShip, int shipped, int delivered, List<Criterion> criteria,
                   List<Map<String, Object>> inspections, List<Shipment> shipments) {}
    private record QualityTotals(int accepted, int rejected, int rework, int initiallyInspected, int reInspected, int reworked) {}

    private final FactoryStore store;

    Fulfilment(FactoryStore store) { this.store = store; }

    @Transactional
    public Criterion addCriterion(String user, CriterionInput input) {
        String label = text(input.label(),100,"an inspection criterion name");
        String instructions = text(input.instruction(),250,"an inspection instruction");
        store.lock.lockFactory();
        var actor = store.access.actor(user);
        actor.require(actor.manager());
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM inspection_criteria WHERE label=?", Integer.class, label) == 0,
            "A criterion with that label already exists.");
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM inspection_criteria", Long.class);
        store.jdbc.update("INSERT INTO inspection_criteria (id,label,instruction) VALUES (?,?,?)", id,label,instructions);
        audit(user, "QUALITY_CRITERION_CREATED", "Criterion " + id, label);
        return new Criterion(id,label,instructions);
    }

    @Transactional
    public Summary inspect(String user,long id,Review input) {
        var notes = text(input.notes(),250,"inspection notes");
        long reviewed = (long)input.accepted()+input.rejected()+input.rework();
        if (input.accepted()<0 || input.rejected()<0 || input.rework()<0 || reviewed<1 || reviewed>2000)
            throw new IllegalArgumentException("Record between 1 and 2000 accepted, rejected or rework units.");
        boolean reinspection = "REWORK".equals(input.kind());
        if (!reinspection && !"INITIAL".equals(input.kind())) throw new IllegalArgumentException("Select initial inspection or re-inspection.");
        String defect = input.rejected()>0 || input.rework()>0 ? text(input.defect(),100,"a defect or rework reason") : null;
        store.lock.lockFactory();
        var actor = store.access.actor(user);
        actor.require(actor.quality());
        var order = store.order(id);
        requireProduced(order);
        state(order.dispatchRef()==null,"This order was already fulfilled by the original dispatch workflow.");
        var quality = totals(order);
        int available = reinspection ? quality.reworked()-quality.reInspected() : order.quantity()-quality.initiallyInspected();
        state(reviewed<=available,"Inspection exceeds the quantity available for the chosen inspection stage.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM inspection_criteria WHERE id=?", Integer.class, input.criteriaId()) == 1,
            "Choose a configured inspection criterion.");
        store.jdbc.update("""
            INSERT INTO quality_inspections (order_id,accepted_quantity,rejected_quantity,rework_quantity,notes,inspector,
                recorded_at,inspection_kind,defect_code,criteria_id)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """,id,input.accepted(),input.rejected(),input.rework(),notes,user,store.now(),input.kind(),defect,input.criteriaId());
        setQualityStatus(order);
        audit(user,"QUALITY_RECORDED","Order "+id, input.kind() + " accepted " + input.accepted() + ", rejected " + input.rejected()
            + ", rework " + input.rework());
        return summary(id);
    }

    @Transactional
    public Summary rework(String user,long id,Rework input) {
        String reason = text(input.reason(),250,"a rework completion description");
        if (input.quantity()<1) throw new IllegalArgumentException("Enter a positive rework quantity.");
        store.lock.lockFactory();
        var actor = store.access.actor(user);
        actor.require(actor.cutting() || actor.quality());
        var order = store.order(id);
        requireProduced(order);
        var quality = totals(order);
        state(input.quantity() <= quality.rework()-quality.reworked(),"Rework completion exceeds pending rework.");
        store.jdbc.update("""
            INSERT INTO quality_rework_completed (order_id,quantity,reason,recorded_by,recorded_at) VALUES (?,?,?,?,?)
            """,id,input.quantity(),reason,user,store.now());
        audit(user,"QUALITY_REWORK_COMPLETED","Order "+id, input.quantity() + " units / " + reason);
        return summary(id);
    }

    @Transactional
    public Summary reserve(String user,long id,Reservation input) {
        String reference = text(input.reference(),100,"a unique shipment reference");
        if (input.quantity()<1) throw new IllegalArgumentException("Enter a positive shipment quantity.");
        store.lock.lockFactory();
        var actor = store.access.actor(user);
        actor.require(actor.operations("Dispatch"));
        var order = store.order(id);
        requireProduced(order);
        Summary balances = summary(id);
        state(input.quantity()<=balances.availableToShip(),"Requested quantity exceeds accepted unreserved stock.");
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM shipments WHERE reference=?", Integer.class, reference)==0,
            "That shipment reference is already used.");
        long shipment = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM shipments", Long.class);
        store.jdbc.update("""
            INSERT INTO shipments (id,order_id,reference,quantity,status,reserved_at) VALUES (?,?,?,?,'RESERVED',?)
            """,shipment,id,reference,input.quantity(),store.now());
        audit(user,"SHIPMENT_RESERVED","Shipment "+shipment,reference);
        return summary(id);
    }

    @Transactional
    public Summary transition(String user,long orderId,long shipmentId,String action,ShipmentAction input) {
        store.lock.lockFactory();
        var actor = store.access.actor(user);
        actor.require(actor.operations("Dispatch"));
        var shipment = one(shipments(orderId).stream().filter(row -> row.id()==shipmentId).toList(),"Shipment");
        switch (action) {
            case "cancel" -> {
                state("RESERVED".equals(shipment.status()),"Only reserved shipments can be cancelled.");
                String reason = text(input.reason(),250,"a shipment cancellation reason");
                store.jdbc.update("UPDATE shipments SET status='CANCELLED' WHERE id=?", shipmentId);
                audit(user,"SHIPMENT_CANCELLED","Shipment "+shipmentId,reason);
            }
            case "ship" -> {
                state("RESERVED".equals(shipment.status()),"Reserve a shipment before releasing it.");
                store.jdbc.update("UPDATE shipments SET status='SHIPPED',shipped_at=? WHERE id=?",store.now(),shipmentId);
                if (summary(orderId).shipped()>=store.order(orderId).quantity())
                    store.jdbc.update("UPDATE factory_orders SET status='DISPATCHED' WHERE id=?",orderId);
                audit(user,"SHIPMENT_RELEASED","Shipment "+shipmentId,shipment.reference());
            }
            case "deliver" -> {
                state("SHIPPED".equals(shipment.status()),"Release the shipment before confirming delivery.");
                LocalDate shipped = store.jdbc.queryForObject("SELECT shipped_at FROM shipments WHERE id=?",
                    (r,n) -> r.getTimestamp(1).toLocalDateTime().toLocalDate(),shipmentId);
                if (input.deliveryDate()==null || input.deliveryDate().isBefore(shipped) ||
                    input.deliveryDate().isAfter(store.now().toLocalDateTime().toLocalDate()))
                    throw new IllegalArgumentException("Choose a delivery date between shipment and today.");
                store.jdbc.update("UPDATE shipments SET status='DELIVERED',delivered_date=? WHERE id=?",input.deliveryDate(),shipmentId);
                audit(user,"DELIVERY_RECORDED","Shipment "+shipmentId,input.deliveryDate().toString());
            }
            default -> throw new IllegalArgumentException("Choose a valid shipment action.");
        }
        return summary(orderId);
    }

    Summary view(String user,long order) {
        var actor = store.access.actor(user);
        actor.require(actor.quality() || actor.operations("Dispatch") || actor.operations("Sales") || actor.financeView());
        return summary(order);
    }

    Summary summary(long id) {
        var order = store.order(id);
        var balances = totals(order);
        var shipments = shipments(id);
        int reservedOrShipped = shipments.stream().filter(row -> !row.status().equals("CANCELLED")).mapToInt(Shipment::quantity).sum();
        int shipped = shipments.stream().filter(row -> List.of("SHIPPED","DELIVERED").contains(row.status())).mapToInt(Shipment::quantity).sum();
        if (order.dispatchRef()!=null) { shipped=order.quantity(); reservedOrShipped=order.quantity(); }
        int delivered = shipments.stream().filter(row -> row.status().equals("DELIVERED")).mapToInt(Shipment::quantity).sum();
        var criteria = store.jdbc.query("SELECT id,label,instruction FROM inspection_criteria ORDER BY label",
            (r,n) -> new Criterion(r.getLong(1),r.getString(2),r.getString(3)));
        var inspections = store.jdbc.queryForList("""
            SELECT q.id,q.inspection_kind,q.accepted_quantity,q.rejected_quantity,q.rework_quantity,q.defect_code,q.notes,q.inspector,q.recorded_at,
                c.label,c.instruction FROM quality_inspections q LEFT JOIN inspection_criteria c ON c.id=q.criteria_id
            WHERE q.order_id=? ORDER BY q.id DESC
            """,id);
        return new Summary(order.quantity(),balances.accepted(),balances.rejected(),balances.rework()-balances.reworked(),
            balances.reworked()-balances.reInspected(),order.quantity()-balances.initiallyInspected(),
            Math.max(0,balances.accepted()-reservedOrShipped),shipped,delivered,criteria,inspections,shipments);
    }

    private List<Shipment> shipments(long order) {
        return store.jdbc.query("SELECT id,reference,quantity,status,delivered_date FROM shipments WHERE order_id=? ORDER BY id DESC",
            (r,n) -> new Shipment(r.getLong(1),r.getString(2),r.getInt(3),r.getString(4),
                r.getDate(5)==null ? null : r.getDate(5).toLocalDate()),order);
    }

    private QualityTotals totals(Order order) {
        var rows = store.jdbc.query("""
            SELECT accepted_quantity,rejected_quantity,rework_quantity,inspection_kind FROM quality_inspections WHERE order_id=?
            """, (r,n) -> {
            int accepted = r.getInt(1);
            var rejected = r.getObject(2,Integer.class);
            return new Object[]{accepted,rejected == null ? order.quantity()-accepted : rejected,r.getInt(3),r.getString(4)};
        },order.id());
        int accepted=0,rejected=0,rework=0,initial=0,reinspected=0;
        for (var row:rows) {
            int a=(Integer)row[0], r=(Integer)row[1], w=(Integer)row[2];
            accepted+=a; rejected+=r; rework+=w;
            if ("INITIAL".equals(row[3])) initial+=a+r+w;
            else reinspected+=a+r+w;
        }
        int reworked = store.jdbc.queryForObject("SELECT COALESCE(SUM(quantity),0) FROM quality_rework_completed WHERE order_id=?",
            Integer.class,order.id());
        return new QualityTotals(accepted,rejected,rework,initial,reinspected,reworked);
    }

    private void setQualityStatus(Order order) {
        var quality = totals(order);
        if (quality.initiallyInspected()<order.quantity() || order.status().equals("DISPATCHED")) return;
        store.jdbc.update("UPDATE factory_orders SET status=? WHERE id=?",
            quality.accepted()==order.quantity() ? "PASSED" : "REJECTED",order.id());
    }

    private void requireProduced(Order order) {
        state(List.of("PRODUCED","PASSED","REJECTED","DISPATCHED").contains(order.status()),
            "Manufacturing must finish before inspection or fulfilment.");
    }

    private void audit(String user,String action,String subject,String detail) {
        store.audit(user,action,subject,detail);
        store.lock.incrementVersion();
    }
}
