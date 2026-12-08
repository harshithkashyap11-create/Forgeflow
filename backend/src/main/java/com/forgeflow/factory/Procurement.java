package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class Procurement {
    record SupplierInput(String name, String contact, String details) {}
    record Supplier(long id, String name, String contact, String details) {}
    record SpecInput(String material, String grade, String profile, int lengthMm, BigDecimal unitCost) {}
    record Spec(long id, long supplierId, String material, String grade, String profile, int lengthMm, BigDecimal unitCost) {}
    record LineInput(long specId, int units) {}
    record Request(long supplierId, LocalDate expectedDate, Long sourceOrder, List<LineInput> lines) {}
    record Purchase(long id, long supplierId, String status, LocalDate expectedDate, Long sourceOrder, String reference,
                    String requestedBy, String approvedBy, List<Line> lines) {}
    record Line(long id, long specId, String material, String grade, String profile, int lengthMm,
                int units, int accepted, BigDecimal unitCost) {}
    record Delivery(String operationReference, String supplierLot, int accepted, int rejected, String notes, String location) {}
    record ReceiptResult(String operationReference, long lineId, String supplierLot, int accepted, int rejected,
                         String notes, String location, Long firstStockId) {}
    record Shortage(long specId, String material, String grade, String profile, int stockLengthMm, Integer units, String finding) {}
    record Workspace(List<Supplier> suppliers, List<Spec> specifications, List<Purchase> purchases, List<Long> productOrderIds) {}
    private record Material(String code, String grade, String profile) {}

    private final FactoryStore store;
    private final ProductEnquiries orders;
    private final InventoryPlanningService inventory;

    Procurement(FactoryStore store, ProductEnquiries orders, InventoryPlanningService inventory) {
        this.store = store;
        this.orders = orders;
        this.inventory = inventory;
    }

    Workspace view(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.procurement() || actor.operations("Inventory"));
        var suppliers = store.jdbc.query("SELECT id,name,contact_name,contact_details FROM suppliers ORDER BY name",
            (r,n) -> new Supplier(r.getLong(1),r.getString(2),r.getString(3),r.getString(4)));
        var specs = store.jdbc.query("""
            SELECT id,supplier_id,material,grade,profile,length_mm,unit_cost FROM supplier_specs ORDER BY supplier_id,material,length_mm
            """, (r,n) -> new Spec(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),r.getInt(6),r.getBigDecimal(7)));
        var purchases = store.jdbc.queryForList("SELECT id FROM purchase_orders ORDER BY id DESC FETCH FIRST 100 ROWS ONLY", Long.class)
            .stream().map(this::purchase).toList();
        return new Workspace(suppliers, specs, purchases, actor.procurement() ? store.jdbc.queryForList("""
            SELECT order_id FROM product_order_specs ORDER BY order_id DESC FETCH FIRST 200 ROWS ONLY
            """, Long.class) : List.of());
    }

    @Transactional
    public Map<String, Long> createSupplier(String username, SupplierInput input) {
        String name = text(input.name(),100,"a supplier name");
        String contact = text(input.contact(),100,"a supplier contact name");
        String details = text(input.details(),250,"supplier contact details");
        store.lock.lockFactory();
        authorizeProcurement(username);
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM suppliers WHERE name=?",Integer.class,name) == 0,
            "A supplier with that name already exists.");
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM suppliers",Long.class);
        store.jdbc.update("INSERT INTO suppliers (id,name,contact_name,contact_details) VALUES (?,?,?,?)",id,name,contact,details);
        audit(username,id,"SUPPLIER_CREATED",name);
        return Map.of("id", id);
    }

    @Transactional
    public Map<String, Long> addSpec(String username, long supplierId, SpecInput input) {
        String material = material(input.material()), grade = material(input.grade()), profile = normalize(input.profile(),60,"a profile");
        BigDecimal cost = money(input.unitCost());
        if (input.lengthMm()<1 || input.lengthMm()>1_000_000) throw new IllegalArgumentException("Enter a stock length of 1–1,000,000 mm.");
        store.lock.lockFactory();
        authorizeProcurement(username);
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM suppliers WHERE id=?",Integer.class,supplierId) == 1,"Supplier was not found.");
        state(store.jdbc.queryForObject("""
            SELECT COUNT(*) FROM supplier_specs WHERE supplier_id=? AND material=? AND grade=? AND profile=? AND length_mm=?
            """,Integer.class,supplierId,material,grade,profile,input.lengthMm()) == 0,"This supplier specification already exists.");
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM supplier_specs",Long.class);
        store.jdbc.update("""
            INSERT INTO supplier_specs (id,supplier_id,material,grade,profile,length_mm,unit_cost) VALUES (?,?,?,?,?,?,?)
            """, id,supplierId,material,grade,profile,input.lengthMm(),cost);
        audit(username,supplierId,"SUPPLIER_SPEC_ADDED","Specification " + id);
        return Map.of("id",id);
    }

    List<Shortage> shortages(String username, long orderId, long supplierId, int kerfMm) {
        authorizeProcurement(username);
        if (kerfMm < 0 || kerfMm >= 1_000_000) throw new IllegalArgumentException("Enter valid saw kerf.");
        var order = orders.detail(orderId);
        var demand = new LinkedHashMap<Material, List<StockCutting.Demand>>();
        long key = 0;
        for (var part : order.components()) {
            var type = new Material(part.material(),part.grade(),part.profile());
            demand.computeIfAbsent(type, ignored -> new ArrayList<>()).add(new StockCutting.Demand(++key,part.lengthMm(),(int)part.quantity()));
        }
        var result = new ArrayList<Shortage>();
        for (var entry : demand.entrySet()) {
            Material type = entry.getKey();
            var required = entry.getValue();
            var existing = store.available(type.code(),type.grade(),type.profile());
            if (fits(existing,required,kerfMm)) continue;
            int longest = required.stream().mapToInt(row -> row.length()+kerfMm).max().orElseThrow();
            var options = store.jdbc.query("""
                SELECT id,length_mm FROM supplier_specs WHERE supplier_id=? AND material=? AND grade=? AND profile=?
                AND length_mm>=? ORDER BY unit_cost,length_mm,id FETCH FIRST 1 ROWS ONLY
                """, (r,n) -> Map.entry(r.getLong(1),r.getInt(2)),supplierId,type.code(),type.grade(),type.profile(),longest);
            if (options.isEmpty()) {
                result.add(new Shortage(0,type.code(),type.grade(),type.profile(),0,null,"No matching supplier stock length."));
                continue;
            }
            var option = options.getFirst();
            int pieces = required.stream().mapToInt(StockCutting.Demand::quantity).sum();
            if (pieces > 2000) {
                result.add(new Shortage(option.getKey(),type.code(),type.grade(),type.profile(),option.getValue(),null,"Demand exceeds the cutting engine limit."));
                continue;
            }
            int trial = 1;
            boolean found = false;
            while (trial <= pieces) {
                var scenario = new ArrayList<>(existing);
                for (int i=1;i<=trial;i++) scenario.add(new StockCutting.Unit(-i,option.getValue(),false));
                if (fits(scenario,required,kerfMm)) { found = true; break; }
                if (trial == pieces) break;
                trial = Math.min(pieces,trial*2);
            }
            result.add(new Shortage(option.getKey(),type.code(),type.grade(),type.profile(),option.getValue(),found ? trial : null,
                found ? "Verified sufficient for this order and current unreserved stock. Quantity is a bounded estimate." :
                    "No verified packing within the replenishment check."));
        }
        return List.copyOf(result);
    }

    private boolean fits(List<StockCutting.Unit> stock, List<StockCutting.Demand> demand, int kerfMm) {
        try {
            new StockCutting().plan(stock,demand,kerfMm,StockCutting.Strategy.BEST_FIT);
            return true;
        } catch (IllegalArgumentException unresolved) {
            return false;
        }
    }

    @Transactional
    public Purchase request(String username, Request input) {
        if (input.expectedDate()==null || input.expectedDate().isBefore(store.now().toLocalDateTime().toLocalDate()) ||
            input.lines()==null || input.lines().isEmpty() || input.lines().size()>50 ||
            input.lines().stream().anyMatch(line -> line == null || line.units()<1 || line.units()>10_000) ||
            input.lines().stream().map(LineInput::specId).distinct().count()!=input.lines().size())
            throw new IllegalArgumentException("Enter a current or future expected date and 1–50 distinct purchase lines.");
        store.lock.lockFactory();
        authorizeProcurement(username);
        if (input.sourceOrder()!=null) store.requireOpenOrder(input.sourceOrder());
        List<ProductEnquiries.Requirement> requirements = input.sourceOrder()==null ? List.of() : orders.detail(input.sourceOrder()).components();
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM purchase_orders",Long.class);
        long lineId = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM purchase_lines",Long.class);
        state(store.jdbc.queryForObject("SELECT COUNT(*) FROM suppliers WHERE id=?",Integer.class,input.supplierId())==1,"Supplier was not found.");
        store.jdbc.update("""
            INSERT INTO purchase_orders (id,supplier_id,status,expected_date,source_order,requested_by) VALUES (?,?,'REQUESTED',?,?,?)
            """,id,input.supplierId(),input.expectedDate(),input.sourceOrder(),username);
        for (var line : input.lines()) {
            var spec = specification(input.supplierId(),line.specId());
            if (!requirements.isEmpty()) state(requirements.stream().anyMatch(part -> part.material().equals(spec.material()) &&
                part.grade().equals(spec.grade()) && part.profile().equals(spec.profile()) && part.lengthMm()<=spec.lengthMm()),
                "Every linked purchase line must match the order BOM.");
            store.jdbc.update("""
                INSERT INTO purchase_lines (id,purchase_id,spec_id,ordered_units,unit_cost) VALUES (?,?,?,?,?)
                """,lineId++,id,spec.id(),line.units(),spec.unitCost());
        }
        audit(username,id,"PURCHASE_REQUESTED",null);
        return purchase(id);
    }

    @Transactional
    public Purchase transition(String username, long id, String action, String reference) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.procurement());
        var order = purchase(id);
        switch (action) {
            case "approve" -> {
                state(order.status().equals("REQUESTED"),"Only an outstanding request can be approved.");
                if (!actor.manager()) {
                    var total = order.lines().stream().map(line -> line.unitCost().multiply(BigDecimal.valueOf(line.units())))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                    var limit = store.profile.operatingContext().purchaseApprovalLimit();
                    actor.require(actor.role().equals("MANAGER") && limit.signum()>0 && total.compareTo(limit)<=0);
                }
                store.jdbc.update("UPDATE purchase_orders SET status='APPROVED',approved_by=? WHERE id=?",username,id);
            }
            case "place" -> {
                state(order.status().equals("APPROVED"),"Approve the request before placing the purchase order.");
                String supplierRef = text(reference,100,"a supplier purchase reference");
                state(store.jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders WHERE supplier_reference=?",Integer.class,supplierRef)==0,
                    "This supplier purchase reference already exists.");
                store.jdbc.update("UPDATE purchase_orders SET status='ORDERED',supplier_reference=? WHERE id=?",supplierRef,id);
            }
            case "cancel" -> {
                state(List.of("REQUESTED","APPROVED","ORDERED").contains(order.status()),"A partially or fully received purchase cannot be cancelled.");
                store.jdbc.update("UPDATE purchase_orders SET status='CANCELLED' WHERE id=?",id);
            }
            default -> throw new IllegalArgumentException("Choose a valid purchase action.");
        }
        audit(username,id,"PURCHASE_" + action.toUpperCase(Locale.ROOT),reference);
        return purchase(id);
    }

    @Transactional
    public ReceiptResult delivery(String username, long lineId, Delivery input) {
        String identity = text(input.operationReference(),70,"a receipt operation reference");
        String lot = text(input.supplierLot(),100,"a supplier lot reference");
        String notes = text(input.notes(),250,"inspection notes");
        String location = input.location()==null || input.location().isBlank() ? null : normalize(input.location(),100,"a stock location");
        if (input.accepted()<0 || input.rejected()<0 || (long)input.accepted()+input.rejected()<1 || (long)input.accepted()+input.rejected()>200)
            throw new IllegalArgumentException("Record 1–200 inspected units in each delivery.");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Inventory"));
        var existing = store.jdbc.query("""
            SELECT operation_ref,line_id,supplier_lot,accepted_units,rejected_units,notes,stock_location,stock_first_id
            FROM purchase_receipts WHERE operation_ref=?
            """,(r,n) -> new ReceiptResult(r.getString(1),r.getLong(2),r.getString(3),r.getInt(4),r.getInt(5),r.getString(6),
                r.getString(7),r.getObject(8,Long.class)),identity);
        if (!existing.isEmpty()) {
            var first = existing.getFirst();
            state(first.lineId()==lineId && first.supplierLot().equals(lot) && first.accepted()==input.accepted()
                && first.rejected()==input.rejected() && first.notes().equals(notes) && Objects.equals(first.location(),location),
                "This operation reference was already used for a different purchase receipt.");
            return first;
        }
        long orderId = one(store.jdbc.queryForList("SELECT purchase_id FROM purchase_lines WHERE id=?",Long.class,lineId),"Purchase line");
        var order = purchase(orderId);
        var line = order.lines().stream().filter(row -> row.id()==lineId).findFirst().orElseThrow();
        state(List.of("ORDERED","PARTIAL").contains(order.status()),"The purchase order has no outstanding delivery.");
        state(input.accepted()+input.rejected()<=line.units()-line.accepted(),"Delivery exceeds the line's outstanding quantity.");
        Long firstStock = null;
        if (input.accepted()>0) {
            var receipt = new FactoryRecords.Receipt(line.material(),lot,line.lengthMm(),input.accepted(),line.unitCost(),
                "PO/" + identity,line.grade(),line.profile(),location);
            firstStock = ((Number)inventory.receiveStock(username,receipt).get("firstStockId")).longValue();
            store.jdbc.update("UPDATE purchase_lines SET accepted_units=accepted_units+? WHERE id=?",input.accepted(),lineId);
        }
        store.jdbc.update("""
            INSERT INTO purchase_receipts (operation_ref,line_id,supplier_lot,accepted_units,rejected_units,notes,stock_location,stock_first_id,recorded_by,recorded_at)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """,identity,lineId,lot,input.accepted(),input.rejected(),notes,location,firstStock,username,store.now());
        boolean complete = store.jdbc.queryForObject("SELECT COUNT(*) FROM purchase_lines WHERE purchase_id=? AND accepted_units<ordered_units",
            Integer.class,orderId)==0;
        store.jdbc.update("UPDATE purchase_orders SET status=? WHERE id=?",complete ? "RECEIVED" : "PARTIAL",orderId);
        audit(username,orderId,"PURCHASE_RECEIPT_RECORDED",identity + " accepted " + input.accepted() + ", rejected " + input.rejected());
        return new ReceiptResult(identity,lineId,lot,input.accepted(),input.rejected(),notes,location,firstStock);
    }

    List<ReceiptResult> receiptHistory(String username, long lineId) {
        var actor = store.access.actor(username);
        actor.require(actor.procurement() || actor.operations("Inventory"));
        return store.jdbc.query("""
            SELECT operation_ref,line_id,supplier_lot,accepted_units,rejected_units,notes,stock_location,stock_first_id
            FROM purchase_receipts WHERE line_id=? ORDER BY recorded_at,operation_ref
            """,(r,n) -> new ReceiptResult(r.getString(1),r.getLong(2),r.getString(3),r.getInt(4),r.getInt(5),r.getString(6),
                r.getString(7),r.getObject(8,Long.class)),lineId);
    }

    private Purchase purchase(long id) {
        var lines = store.jdbc.query("""
            SELECT l.id,s.id,s.material,s.grade,s.profile,s.length_mm,l.ordered_units,l.accepted_units,l.unit_cost
            FROM purchase_lines l JOIN supplier_specs s ON s.id=l.spec_id WHERE l.purchase_id=? ORDER BY l.id
            """,(r,n) -> new Line(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),r.getInt(6),r.getInt(7),
                r.getInt(8),r.getBigDecimal(9)),id);
        return one(store.jdbc.query("""
            SELECT supplier_id,status,expected_date,source_order,supplier_reference,requested_by,approved_by FROM purchase_orders WHERE id=?
            """,(r,n) -> new Purchase(id,r.getLong(1),r.getString(2),r.getDate(3).toLocalDate(),r.getObject(4,Long.class),
                r.getString(5),r.getString(6),r.getString(7),lines),id),"Purchase order");
    }

    private Spec specification(long supplier, long id) {
        return one(store.jdbc.query("""
            SELECT material,grade,profile,length_mm,unit_cost FROM supplier_specs WHERE id=? AND supplier_id=?
            """,(r,n) -> new Spec(id,supplier,r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getBigDecimal(5)),id,supplier),
                "Supplier specification");
    }

    private void authorizeProcurement(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.procurement());
    }

    private String normalize(String value,int maximum,String label) {
        return text(value,maximum,label).toUpperCase(Locale.ROOT);
    }

    private void audit(String username,long id,String action,String rationale) {
        store.audit(username,action,"Procurement " + id,rationale);
        store.lock.incrementVersion();
    }
}
