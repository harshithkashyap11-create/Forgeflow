package com.forgeflow.factory;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryStore.*;

@Service
class ProductCatalogue {
    record Component(String code, String material, String grade, String profile, int lengthMm, int quantity,
                     BigDecimal materialCostPerMeter) {}
    record Operation(String code, String skill, int minutesPerUnit, List<String> dependsOn) {}
    record Publication(String code, String name, List<Component> components, List<Operation> operations) {}
    record Entry(long id, String code, int revision, String name) {}
    record Revision(long id, String code, int revision, String name, List<Component> components, List<Operation> operations) {}

    private final FactoryStore store;

    ProductCatalogue(FactoryStore store) {
        this.store = store;
    }

    List<Entry> latest(String username) {
        requireRead(username);
        return store.jdbc.query("""
            SELECT r.id,r.product_code,r.revision,r.name FROM product_revisions r
            WHERE r.revision=(SELECT MAX(x.revision) FROM product_revisions x WHERE x.product_code=r.product_code)
            ORDER BY r.product_code
            """, (r, n) -> new Entry(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4)));
    }

    Revision find(String username, long id) {
        requireRead(username);
        return revision(id);
    }

    Revision revision(long id) {
        var product = one(store.jdbc.query("""
            SELECT product_code,revision,name FROM product_revisions WHERE id=?
            """, (r, n) -> new Entry(id, r.getString(1), r.getInt(2), r.getString(3)), id), "Product revision");
        var components = store.jdbc.query("""
            SELECT component_code,material_code,grade,profile,length_mm,quantity,material_cost_per_meter
            FROM product_components WHERE revision_id=? ORDER BY position_no
            """, (r, n) -> new Component(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                r.getInt(5), r.getInt(6), r.getBigDecimal(7)), id);
        Map<String, List<String>> predecessors = new HashMap<>();
        store.jdbc.query("""
            SELECT operation_code,predecessor_code FROM product_route_edges WHERE revision_id=? ORDER BY predecessor_code
            """, row -> {
            predecessors.computeIfAbsent(row.getString(1), ignored -> new ArrayList<>()).add(row.getString(2));
        }, id);
        var operations = store.jdbc.query("""
            SELECT operation_code,skill_code,minutes_per_unit FROM product_operations
            WHERE revision_id=? ORDER BY position_no
            """, (r, n) -> new Operation(r.getString(1), r.getString(2), r.getInt(3),
                List.copyOf(predecessors.getOrDefault(r.getString(1), List.of()))), id);
        return new Revision(id, product.code(), product.revision(), product.name(), components, operations);
    }

    @Transactional
    public Revision publish(String username, Publication input) {
        String product = material(input.code());
        String name = text(input.name(), 100, "a product name");
        var components = components(input.components());
        var operations = route(input.operations());
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.manager());
        var skills = new HashSet<>(store.jdbc.queryForList("SELECT code FROM factory_skills", String.class));
        if (operations.stream().anyMatch(op -> !skills.contains(op.skill())))
            throw new IllegalArgumentException("Every operation needs a configured skill.");
        int version = store.jdbc.queryForObject(
            "SELECT COALESCE(MAX(revision),0)+1 FROM product_revisions WHERE product_code=?", Integer.class, product);
        if (version == 1) store.jdbc.update("INSERT INTO products (code) VALUES (?)", product);
        long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM product_revisions", Long.class);
        store.jdbc.update("""
            INSERT INTO product_revisions (id,product_code,revision,name,created_epoch,actor) VALUES (?,?,?,?,?,?)
            """, id, product, version, name, store.nowInstant().getEpochSecond(), username);
        int position = 1;
        for (var part : components) {
            store.jdbc.update("""
                INSERT INTO product_components (revision_id,component_code,position_no,material_code,grade,profile,length_mm,quantity,material_cost_per_meter)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, id, part.code(), position++, part.material(), part.grade(), part.profile(),
                    part.lengthMm(), part.quantity(), part.materialCostPerMeter());
        }
        position = 1;
        for (var step : operations) {
            store.jdbc.update("""
                INSERT INTO product_operations (revision_id,operation_code,position_no,skill_code,minutes_per_unit)
                VALUES (?,?,?,?,?)
                """, id, step.code(), position++, step.skill(), step.minutesPerUnit());
        }
        for (var step : operations)
            for (String predecessor : step.dependsOn())
                store.jdbc.update("INSERT INTO product_route_edges (revision_id,operation_code,predecessor_code) VALUES (?,?,?)",
                    id, step.code(), predecessor);
        store.audit(username, "PRODUCT_REVISION_PUBLISHED", product, "Revision " + version);
        store.lock.incrementVersion();
        return revision(id);
    }

    private List<Component> components(List<Component> input) {
        if (input == null || input.isEmpty() || input.size() > 100)
            throw new IllegalArgumentException("Specify 1–100 product components.");
        var codes = new HashSet<String>();
        var valid = new ArrayList<Component>();
        for (var part : input) {
            if (part == null || part.lengthMm() < 1 || part.lengthMm() > 1_000_000 || part.quantity() < 1 || part.quantity() > 2000)
                throw new IllegalArgumentException("Each component needs a positive length and quantity.");
            String code = material(part.code());
            if (!codes.add(code)) throw new IllegalArgumentException("Component codes must be unique within a product.");
            valid.add(new Component(code, material(part.material()), material(part.grade()), text(part.profile(), 60, "a material profile").toUpperCase(java.util.Locale.ROOT),
                part.lengthMm(), part.quantity(), money(part.materialCostPerMeter())));
        }
        return List.copyOf(valid);
    }

    private List<Operation> route(List<Operation> input) {
        if (input == null || input.isEmpty() || input.size() > 100)
            throw new IllegalArgumentException("Specify 1–100 manufacturing operations.");
        Map<String, Operation> steps = new LinkedHashMap<>();
        for (var row : input) {
            if (row == null || row.minutesPerUnit() < 1 || row.minutesPerUnit() > 1440 ||
                row.dependsOn() == null || row.dependsOn().size() > 100)
                throw new IllegalArgumentException("Each operation needs a duration and a list of predecessor operations.");
            String code = material(row.code());
            var dependsOn = row.dependsOn().stream().map(FactoryStore::material).distinct().sorted().toList();
            if (steps.putIfAbsent(code, new Operation(code, material(row.skill()), row.minutesPerUnit(), dependsOn)) != null)
                throw new IllegalArgumentException("Operation codes must be unique within a route.");
        }
        Map<String, Integer> waitingFor = new LinkedHashMap<>();
        Map<String, List<String>> successors = new HashMap<>();
        for (var step : steps.values()) {
            waitingFor.put(step.code(), step.dependsOn().size());
            for (String dependency : step.dependsOn()) {
                if (!steps.containsKey(dependency)) throw new IllegalArgumentException("Unknown predecessor " + dependency + ".");
                successors.computeIfAbsent(dependency, ignored -> new ArrayList<>()).add(step.code());
            }
        }
        var ready = new ArrayDeque<String>();
        waitingFor.forEach((code, count) -> { if (count == 0) ready.add(code); });
        var ordered = new ArrayList<Operation>();
        while (!ready.isEmpty()) {
            String code = ready.remove();
            ordered.add(steps.get(code));
            for (String successor : successors.getOrDefault(code, List.of()))
                if (waitingFor.merge(successor, -1, Integer::sum) == 0) ready.add(successor);
        }
        if (ordered.size() != steps.size()) throw new IllegalArgumentException("Manufacturing dependencies contain a cycle.");
        String problem = RoutedOperationDependencies.problem(ordered);
        if (problem != null) throw new IllegalArgumentException(problem);
        return List.copyOf(ordered);
    }

    private void requireRead(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales") || actor.cutting() || actor.procurement() || actor.financeView() || actor.quality());
    }
}
