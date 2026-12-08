package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.OrderKnapsack;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.algorithms.StockCutting;
import com.forgeflow.factorytime.FactoryCalendar;
import com.forgeflow.factorytime.FactoryTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static com.forgeflow.factory.FactoryStore.*;

@Service
class OrderSelection {
    record Request(List<Long> priority, int capacityMinutes, int kerfMm, LocalDateTime start, LocalDateTime end) {}
    record Overrides(BigDecimal materialMultiplier, boolean allowRemnants, Long unavailableMachine, Shift additionalShift,
                     ProductEnquiries.Hypothetical newOrder) {
        static Overrides baseline() { return new Overrides(BigDecimal.ONE,true,null,null,null); }
    }
    record Shift(long employeeId, LocalTime start, LocalTime end) {}
    record Candidate(long orderId, Integer quoteVersion, int minutes, BigDecimal expectedContribution, String recommendation, String reason, BigDecimal estimatedCost, BigDecimal price) {}
    record Economics(BigDecimal revenue, BigDecimal materialCost, BigDecimal directCost, BigDecimal contribution) {}
    record Assessment(Request input, List<Candidate> candidates, OrderKnapsack.Result knapsack, OrderKnapsack.Result sequential,
                      boolean feasible, List<String> issues, List<SchedulingStrategy.Placement> schedule,
                      List<RoutedProduction.PackedBar> packing, Economics economics) {}
    record Review(long id, long planningVersion, String policy, String author, String approver, Assessment assessment) {}
    record Summary(long id, long planningVersion, String author, String approver) {}
    private record Material(String code, String grade, String profile) {}
    private static final String POLICY = "0/1 KNAPSACK MINUTES";
    private final FactoryStore store;
    private final ProductEnquiries orders;
    private final FactoryCalendar calendar;
    private final FactoryTime time;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final RoutedProduction routed;

    OrderSelection(FactoryStore store, ProductEnquiries orders, FactoryCalendar calendar, FactoryTime time,
                   org.springframework.transaction.PlatformTransactionManager tx, ObjectMapper json, RoutedProduction routed) {
        this.routed = routed;
        this.store = store;
        this.orders = orders;
        this.calendar = calendar;
        this.time = time;
        this.tx = new TransactionTemplate(tx);
        this.json = json;
    }

    List<Summary> list(String username) {
        authorize(username);
        return store.jdbc.query("""
            SELECT id,planning_version,proposed_by,approved_by FROM order_selection_reviews
            ORDER BY id DESC FETCH FIRST 30 ROWS ONLY
            """, (r, n) -> new Summary(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4)));
    }

    Review read(String username, long id) {
        authorize(username);
        return read(id);
    }

    Review propose(String username, Request input) {
        authorize(username);
        if (input == null || input.priority() == null || input.priority().isEmpty())
            throw new IllegalArgumentException("Choose product orders to assess.");
        validate(input);
        long planningVersion = store.lock.version();
        var assessment = assess(input, Overrides.baseline(), false);
        String payload = json.writeValueAsString(assessment);
        return tx.execute(status -> {
            store.lock.lockFactory();
            authorize(username);
            state(store.lock.version() == planningVersion, "Factory planning changed during assessment. Generate a new review.");
            long id = store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM order_selection_reviews", Long.class);
            store.jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                    INSERT INTO order_selection_reviews (id,planning_version,algorithm,proposed_by,proposed_epoch,result_json)
                    VALUES (?,?,?,?,?,?)
                    """);
                statement.setLong(1, id);
                statement.setLong(2, planningVersion);
                statement.setString(3, POLICY);
                statement.setString(4, username);
                statement.setLong(5, store.nowInstant().getEpochSecond());
                statement.setCharacterStream(6, new java.io.StringReader(payload), payload.length());
                return statement;
            });
            store.audit(username, "ORDER_SELECTION_PROPOSED", "Selection " + id, POLICY);
            return new Review(id, planningVersion, POLICY, username, null, assessment);
        });
    }

    void validate(Request input) {
        if (input == null || input.priority() == null || input.priority().size() > 100 ||
            input.priority().stream().anyMatch(id -> id == null || id <= 0) ||
            input.priority().stream().distinct().count() != input.priority().size() || input.start() == null || input.end() == null ||
            input.kerfMm() < 0 || input.kerfMm() >= 1_000_000 || input.capacityMinutes() < 1 || input.capacityMinutes() > 10_080)
            throw new IllegalArgumentException("Enter 1–100 distinct product orders, capacity, kerf, and a planning window.");
        var start = time.instant(input.start());
        var end = time.instant(input.end());
        if (start.isBefore(store.nowInstant()) || !start.isBefore(end) || Duration.between(start, end).compareTo(Duration.ofDays(7)) > 0 ||
            input.start().getNano() != 0 || input.end().getNano() != 0)
            throw new IllegalArgumentException("Enter a future whole-second planning window of up to seven days.");

    }

    Assessment assess(Request input, Overrides overrides, boolean sequentialModel) {
        var priority = new ArrayList<>(input.priority().stream().map(orders::detail).toList());
        if (overrides.newOrder() != null) priority.add(orders.hypothetical(overrides.newOrder()));
        var candidates = new ArrayList<Candidate>();
        var dpInput = new ArrayList<OrderKnapsack.Candidate>();
        var currentDate = time.local(store.nowInstant()).toLocalDate();
        for (var order : priority) {
            int minutes = Math.toIntExact(order.operations().stream().mapToLong(step -> step.minutesPerUnit() * (long) order.quantity()).sum());
            var quote = order.quotations().stream().findFirst().orElse(null);
            var price = quote == null ? BigDecimal.ZERO : quote.price();
            var estimated = quote == null ? BigDecimal.ZERO : quote.totalCost()
                .add(quote.materialCost().multiply(overrides.materialMultiplier().subtract(BigDecimal.ONE)))
                .setScale(2, RoundingMode.HALF_UP);
            var amount = price.subtract(estimated);
            Integer quoteVersion = quote == null ? null : quote.version();
            if (quote == null || !quote.status().equals("ACCEPTED") || quote.validUntil().isBefore(currentDate)) {
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "POSTPONE", "A current quotation must be accepted.", estimated, price));
            } else if (amount.signum() <= 0) {
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "REJECT", "Estimated direct contribution is zero or negative.", estimated, price));
            } else {
                dpInput.add(new OrderKnapsack.Candidate(order.id(), minutes, amount.movePointRight(2).longValueExact()));
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "ELIGIBLE", "Accepted quotation and positive estimated contribution.", estimated, price));
            }
        }
        var algorithm = new OrderKnapsack();
        var baseline = algorithm.sequential(dpInput, input.capacityMinutes());
        var result = sequentialModel ? baseline : algorithm.select(dpInput, input.capacityMinutes());
        var chosen = priority.stream().filter(order -> result.orderIds().contains(order.id())).toList();
        var issues = new ArrayList<String>();
        var placements = new ArrayList<SchedulingStrategy.Placement>();
        var packing = new ArrayList<RoutedProduction.PackedBar>();
        Map<Long, BigDecimal> materialCost = new HashMap<>();
        if (!chosen.isEmpty()) {
            var committed = store.jdbc.queryForList("SELECT q.order_id FROM product_quotations q WHERE q.status='CONFIRMED' AND NOT EXISTS (SELECT 1 FROM routed_batch_orders r WHERE r.order_id=q.order_id) ORDER BY q.order_id", Long.class);
            var requirements = new ArrayList<ProductEnquiries.Detail>();
            for (Long id : committed) requirements.add(orders.detail(id));
            requirements.addAll(chosen);
            checkMaterials(input.kerfMm(), requirements, issues, packing, materialCost, overrides.allowRemnants());
            checkSchedule(input, requirements, issues, placements, overrides);
        }
        boolean feasible = !chosen.isEmpty() && issues.isEmpty();
        var recommendations = candidates.stream().map(candidate -> {
            if (!candidate.recommendation().equals("ELIGIBLE")) return candidate;
            boolean selected = result.orderIds().contains(candidate.orderId());
            String recommendation = selected && feasible ? "ACCEPT" : "POSTPONE";
            String reason = selected ? feasible ? "Selected and feasible in the bounded planning window."
                : "The selected set could not pass material or capacity checks." : "Excluded by the aggregate minutes and contribution model.";
            return new Candidate(candidate.orderId(), candidate.quoteVersion(), candidate.minutes(),
                candidate.expectedContribution(), recommendation, reason, candidate.estimatedCost(), candidate.price());
        }).toList();
        var economics = feasible ? valuePlacement(chosen, materialCost, overrides.materialMultiplier()) : null;
        return new Assessment(input, recommendations, result, baseline, feasible, List.copyOf(issues), List.copyOf(placements),
            List.copyOf(packing), economics);
    }

    private Economics valuePlacement(List<ProductEnquiries.Detail> orders, Map<Long, BigDecimal> materialByOrder,
                                     BigDecimal materialMultiplier) {
        BigDecimal material = BigDecimal.ZERO, quotedOtherCosts = BigDecimal.ZERO, revenue = BigDecimal.ZERO;
        for (var order : orders) {
            var quote = order.quotations().getFirst();
            material = material.add(materialByOrder.get(order.id()).multiply(materialMultiplier).setScale(2, RoundingMode.HALF_UP));
            quotedOtherCosts = quotedOtherCosts.add(quote.totalCost().subtract(quote.materialCost()));
            revenue = revenue.add(quote.price());
        }
        BigDecimal directCost = material.add(quotedOtherCosts);
        return new Economics(revenue, material, directCost, revenue.subtract(directCost));
    }

    Review approve(String username, long id) {
        return tx.execute(status -> {
            store.lock.lockFactory();
            authorize(username);
            store.profile.requireOpenForNewWork();
            var review = read(id);
            state(review.approver() == null && review.assessment().feasible(), "Choose an unapproved feasible order review.");
            state(store.lock.version() == review.planningVersion(), "The assessment is stale. Generate a new review.");
            state(review.assessment().schedule().stream().noneMatch(slot -> time.instant(slot.start()).isBefore(store.nowInstant())),
                "The assessed planning window has expired.");
            for (var candidate : review.assessment().candidates()) {
                if (!candidate.recommendation().equals("ACCEPT")) continue;
                state(store.jdbc.update("""
                    UPDATE product_quotations SET status='CONFIRMED' WHERE order_id=? AND quote_version=?
                    AND status='ACCEPTED' AND valid_until>=?
                    """, candidate.orderId(), candidate.quoteVersion(), time.local(store.nowInstant()).toLocalDate()) == 1,
                    "A selected quotation changed or expired. Generate a new review.");
                store.jdbc.update("UPDATE factory_orders SET status='APPROVED' WHERE id=?", candidate.orderId());
                store.audit(username, "PRODUCT_ORDER_CONFIRMED", "Order " + candidate.orderId(), "Selection " + id);
            }
            state(review.assessment().packing() != null, "Generate a current review with a captured cutting plan.");
            routed.publish(username, review);
            store.jdbc.update("UPDATE order_selection_reviews SET approved_by=?,approved_epoch=? WHERE id=?",
                username, store.nowInstant().getEpochSecond(), id);
            store.audit(username, "ORDER_SELECTION_APPROVED", "Selection " + id, POLICY);
            store.lock.incrementVersion();
            return read(id);
        });
    }

    private void checkMaterials(int kerf, List<ProductEnquiries.Detail> group, List<String> issues,
                                List<RoutedProduction.PackedBar> packing, Map<Long, BigDecimal> materialCost, boolean allowRemnants) {
        var demand = new LinkedHashMap<Material, List<StockCutting.Demand>>();
        long item = 0;
        var pieces = new HashMap<Long, RoutedProduction.Cut>();
        for (var order : group) for (var part : order.components()) {
            var key = new Material(part.material(), part.grade(), part.profile());
            demand.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new StockCutting.Demand(++item, part.lengthMm(), (int) part.quantity()));
            pieces.put(item, new RoutedProduction.Cut(order.id(), part.code(), part.lengthMm(), (int) part.quantity()));
        }
        int minimumRemnant = store.profile.remnantMinimum();
        for (var entry : demand.entrySet()) {
            var key = entry.getKey();
            try {
                var stock = store.pricedStock(key.code(), key.grade(), key.profile());
                var available = stock.stream().map(PricedStock::unit).filter(unit -> allowRemnants || !unit.remnant()).toList();
                var values = new HashMap<Long, BigDecimal>();
                stock.forEach(unit -> values.put(unit.unit().id(), unit.cost()));
                var result = new StockCutting().plan(available, entry.getValue(), kerf, StockCutting.Strategy.BEST_FIT);
                for (var bar : result.bars()) {
                    var cuts = bar.cuts().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(cut -> {
                        var piece = pieces.get(cut.getKey());
                        return new RoutedProduction.Cut(piece.orderId(), piece.component(), piece.length(), cut.getValue());
                    }).toList();
                    packing.add(new RoutedProduction.PackedBar(bar.stockId(), bar.remaining(), cuts));
                    int reusable = bar.remaining() >= minimumRemnant ? bar.remaining() : 0;
                    RoutedProduction.allocateMaterial(values.get(bar.stockId()), bar.stockLength(), reusable, cuts, materialCost);
                }
            } catch (IllegalArgumentException limited) {
                issues.add(key.code() + " / " + key.grade() + " / " + key.profile() + ". " + limited.getMessage());
            }
        }
    }

    private void checkSchedule(Request input, List<ProductEnquiries.Detail> group, List<String> issues,
                               List<SchedulingStrategy.Placement> placements, Overrides overrides) {
        if (group.stream().mapToLong(order -> order.operations().size()).sum() > 200) {
            issues.add("The selection and existing product commitments exceed the 200-operation evaluation budget.");
            return;
        }
        if (group.stream().anyMatch(order -> order.operations().stream().noneMatch(step -> step.skill().equals("CUTTING")))) {
            issues.add("Each routed product must include a cutting operation to reconcile its material.");
            return;
        }
        var employees = new ArrayList<>(store.planningEmployees(calendar, input.start(), input.end(), false));
        if (overrides.additionalShift() != null) {
            var shift = overrides.additionalShift();
            var resource = employees.stream().filter(employee -> employee.id()==shift.employeeId()).findFirst();
            if (resource.isPresent()) {
                var employee = resource.get();
                employees.add(new SchedulingStrategy.Employee(employee.id(),employee.skills(),shift.start(),shift.end(),List.of(),employee.leave()));
            } else issues.add("The employee for the added shift is unavailable.");
        }
        var machines = store.jdbc.query("""
            SELECT m.id,m.skill FROM machines m WHERE m.active=1 AND NOT EXISTS
              (SELECT 1 FROM resource_disruptions d WHERE d.kind='MACHINE' AND d.resource_id=m.id) ORDER BY m.id
            """, (r, n) -> new SchedulingStrategy.Machine(r.getLong(1), r.getString(2))).stream()
            .filter(machine -> overrides.unavailableMachine()==null || machine.id()!=overrides.unavailableMachine()).toList();
        var bookings = new ArrayList<>(store.jdbc.query("""
            SELECT employee_id,machine_id,start_epoch,end_epoch,status FROM assignments
            WHERE status IN ('IN_PROGRESS','PAUSED') OR (status='ASSIGNED' AND start_epoch<? AND end_epoch>?)
            """, (r, n) -> {
            boolean protectedWork = !r.getString(5).equals("ASSIGNED");
            return new SchedulingStrategy.Booking(r.getLong(1), r.getLong(2),
                protectedWork ? input.start() : time.local(java.time.Instant.ofEpochSecond(r.getLong(3))),
                protectedWork ? input.end() : time.local(java.time.Instant.ofEpochSecond(r.getLong(4))));
        }, time.instant(input.end()).getEpochSecond(), time.instant(input.start()).getEpochSecond()));
        var holidays = calendar.holidays();
        record Step(ProductEnquiries.Detail order, ProductCatalogue.Operation operation) {
            String code() { return order.id() + "/" + operation.code(); }
            boolean cutting() { return operation.skill().equals("CUTTING"); }
        }
        var route = group.stream().sorted(Comparator.comparing(ProductEnquiries.Detail::deliveryDate))
            .flatMap(order -> order.operations().stream().map(operation -> new Step(order, operation)))
            .sorted(Comparator.comparing(step -> !step.cutting())).toList();
        var batchCutting = route.stream().filter(Step::cutting).map(Step::code).toList();
        Map<String, LocalDateTime> after = new HashMap<>();
        for (var step : route) {
            var order = step.order();
            var operation = step.operation();
            String code = step.code();
            var deadline = order.deliveryDate().plusDays(1).atStartOfDay();
            var end = deadline.isBefore(input.end()) ? deadline : input.end();
            var start = input.start();
            var dependencies = new java.util.LinkedHashSet<String>();
            operation.dependsOn().forEach(predecessor -> dependencies.add(order.id() + "/" + predecessor));
            if (!step.cutting()) dependencies.addAll(batchCutting);
            if (!after.keySet().containsAll(dependencies)) {
                issues.add(code + " has an unscheduled predecessor.");
                continue;
            }
            for (String dependency : dependencies) {
                if (after.get(dependency).isAfter(start)) start = after.get(dependency);
            }
            long seconds = operation.minutesPerUnit() * 60L * order.quantity();
            if (seconds > 86400 || !start.isBefore(end)) {
                issues.add(code + " exceeds the operation duration or delivery window supported by the scheduler.");
                continue;
            }
            try {
                var proposal = new GreedyScheduler().schedule(new SchedulingStrategy.Input(start, end,
                    List.of(new SchedulingStrategy.Job(code, operation.skill(), seconds)), employees, machines, bookings, time.zoneId(), holidays));
                if (proposal.assignments().isEmpty()) {
                    issues.add(code + ". " + proposal.unscheduled().getFirst().reason());
                    continue;
                }
                var slot = proposal.assignments().getFirst();
                placements.add(slot);
                after.put(code, slot.end());
                bookings.add(new SchedulingStrategy.Booking(slot.employeeId(), slot.machineId(), slot.start(), slot.end()));
            } catch (IllegalArgumentException limited) {
                issues.add(code + ". " + limited.getMessage());
            }
        }
    }

    private Review read(long id) {
        return one(store.jdbc.query("""
            SELECT planning_version,algorithm,proposed_by,approved_by,result_json FROM order_selection_reviews WHERE id=?
            """, (r, n) -> new Review(id, r.getLong(1), r.getString(2), r.getString(3), r.getString(4),
                json.readValue(r.getString(5), Assessment.class)), id), "Order selection review");
    }

    private void authorize(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.manager());
    }
}
