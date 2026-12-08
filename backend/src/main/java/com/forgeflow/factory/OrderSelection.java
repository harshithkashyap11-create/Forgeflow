package com.forgeflow.factory;

import com.forgeflow.algorithms.GreedyScheduler;
import com.forgeflow.algorithms.OrderKnapsack;
import com.forgeflow.algorithms.SchedulingStrategy;
import com.forgeflow.algorithms.StockCutting;
import com.forgeflow.factorytime.AvailabilityRules;
import com.forgeflow.factorytime.FactoryCalendar;
import com.forgeflow.factorytime.FactoryTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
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
    record Candidate(long orderId, Integer quoteVersion, int minutes, BigDecimal expectedContribution, String recommendation,
                     String reason, BigDecimal estimatedCost, BigDecimal price, LocalDate deliveryDate, LocalDate validUntil) {}
    record Economics(BigDecimal revenue, BigDecimal materialCost, BigDecimal directCost, BigDecimal contribution) {}
    enum Outcome { HEURISTIC_FEASIBLE, PROVEN_INFEASIBLE, SEARCH_LIMIT, UNKNOWN, NO_ELIGIBLE_SELECTION }
    record Check(String stage, String subject, String status, String detail) {}
    record Alternative(String strategy, List<Long> orderIds, Outcome outcome, List<String> issues, List<Check> checks,
                       Economics economics) {}
    record Assessment(Request input, List<Candidate> candidates, OrderKnapsack.Result knapsack, OrderKnapsack.Result sequential,
                      boolean feasible, List<String> issues, List<SchedulingStrategy.Placement> schedule,
                      List<RoutedProduction.PackedBar> packing, Economics economics, List<Long> selectedOrderIds,
                      List<Alternative> alternatives, Integer evaluationLimit) {
        Assessment commercialView() {
            return new Assessment(input, candidates, knapsack, sequential, feasible, issues, List.of(), List.of(), economics,
                selectedOrderIds, alternatives, evaluationLimit);
        }
    }
    record Review(long id, long planningVersion, String policy, String author, String approver, Assessment assessment,
                  boolean stale) {}
    record Summary(long id, long planningVersion, String author, String approver, boolean stale) {}
    private record Evaluation(Alternative alternative, List<SchedulingStrategy.Placement> schedule,
                              List<RoutedProduction.PackedBar> packing) {}
    private static final int MAX_EVALUATIONS = 8;
    record Material(String code, String grade, String profile) {
        static Material of(ProductEnquiries.Requirement part) {
            return new Material(part.material(), part.grade(), part.profile());
        }
    }
    record MaterialStock(Material material, List<FactoryStore.PricedStock> units) {}
    record DecisionInputs(Instant capturedAt, String zone, String currency, List<ProductEnquiries.Detail> priority,
                          ProductEnquiries.Detail hypothetical, List<ProductEnquiries.Detail> committed,
                          List<MaterialStock> stock, int minimumRemnantMm,
                          List<SchedulingStrategy.Employee> employees, List<SchedulingStrategy.Machine> machines,
                          List<SchedulingStrategy.Booking> bookings, Set<LocalDate> holidays) {
        boolean complete() {
            return capturedAt != null && zone != null && currency != null && priority != null && committed != null && stock != null
                && minimumRemnantMm >= 1 && employees != null && machines != null && bookings != null && holidays != null
                && Stream.concat(Stream.concat(priority.stream(),committed.stream()),Stream.ofNullable(hypothetical))
                    .allMatch(order -> order != null && order.deliveryDate() != null && order.components() != null
                        && order.operations() != null && order.quotations() != null)
                && stock.stream().allMatch(group -> group != null && group.material() != null && group.units() != null);
        }
    }
    record DecisionLimits(int orderSets, int routedOperations, int operationSeconds, StockCutting.Limits cutting,
                          GreedyScheduler.Limits scheduling) {}
    private static final int MAX_ROUTED_OPERATIONS = 200;
    private static final int MAX_OPERATION_SECONDS = 86400;

    static DecisionLimits limits() {
        return new DecisionLimits(MAX_EVALUATIONS, MAX_ROUTED_OPERATIONS, MAX_OPERATION_SECONDS,
            StockCutting.limits(), GreedyScheduler.limits());
    }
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
        authorizeRead(username);
        long currentVersion = store.lock.version();
        return store.jdbc.query("""
            SELECT id,planning_version,proposed_by,approved_by FROM order_selection_reviews
            ORDER BY id DESC FETCH FIRST 30 ROWS ONLY
            """, (r, n) -> new Summary(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4),
                r.getString(4) == null && r.getLong(2) != currentVersion));
    }

    Review read(String username, long id) {
        var actor = authorizeRead(username);
        var review = read(id);
        return actor.manager() ? review : new Review(review.id(), review.planningVersion(), review.policy(), review.author(),
            review.approver(), review.assessment().commercialView(), review.stale());
    }

    Review propose(String username, Request input) {
        authorize(username);
        if (input == null || input.priority() == null || input.priority().isEmpty())
            throw new IllegalArgumentException("Choose product orders to assess.");
        validate(input);
        long planningVersion = store.lock.version();
        var assessment = assess(input, Overrides.baseline(), false, capture(input, null));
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
            return new Review(id, planningVersion, POLICY, username, null, assessment, false);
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

    DecisionInputs capture(Request input, ProductEnquiries.Hypothetical hypothetical) {
        Instant capturedAt = store.nowInstant();
        var priority = input.priority().stream().map(id -> {
            store.requireOpenOrder(id);
            return orders.detail(id);
        }).toList();
        var newOrder = hypothetical == null ? null : orders.hypothetical(hypothetical);
        var committed = store.jdbc.queryForList("""
            SELECT q.order_id FROM product_quotations q JOIN factory_orders o ON o.id=q.order_id
            WHERE q.status='CONFIRMED' AND o.lifecycle_status IS NULL
            AND NOT EXISTS (SELECT 1 FROM routed_batch_orders r WHERE r.order_id=q.order_id) ORDER BY q.order_id
            """, Long.class).stream().map(orders::detail).toList();
        var stock = Stream.concat(Stream.concat(priority.stream(), committed.stream()),
                Stream.ofNullable(newOrder)).flatMap(order -> order.components().stream())
            .map(Material::of).distinct()
            .map(key -> new MaterialStock(key, store.pricedStock(key.code(), key.grade(), key.profile()))).toList();
        var bookings = store.jdbc.query("""
            SELECT employee_id,machine_id,start_epoch,end_epoch,status FROM assignments
            WHERE status IN ('IN_PROGRESS','PAUSED') OR (status='ASSIGNED' AND start_epoch<? AND end_epoch>?)
            ORDER BY id
            """, (r, n) -> {
            boolean protectedWork = !r.getString(5).equals("ASSIGNED");
            return new SchedulingStrategy.Booking(r.getLong(1), r.getLong(2),
                protectedWork ? input.start() : time.local(Instant.ofEpochSecond(r.getLong(3))),
                protectedWork ? input.end() : time.local(Instant.ofEpochSecond(r.getLong(4))));
        }, time.instant(input.end()).getEpochSecond(), time.instant(input.start()).getEpochSecond());
        return new DecisionInputs(capturedAt, time.zone(), store.profile.operatingContext().currency(), priority, newOrder, committed, stock, store.profile.remnantMinimum(),
            store.planningEmployees(calendar, input.start(), input.end(), false), store.planningMachines(),
            bookings, calendar.holidays());
    }

    Assessment assess(Request input, Overrides overrides, boolean sequentialModel, DecisionInputs captured) {
        var priority = new ArrayList<>(captured.priority());
        if (overrides.newOrder() != null) priority.add(captured.hypothetical());
        var candidates = new ArrayList<Candidate>();
        var dpInput = new ArrayList<OrderKnapsack.Candidate>();
        var currentDate = LocalDate.ofInstant(captured.capturedAt(), ZoneId.of(captured.zone()));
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
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "POSTPONE", "A current quotation must be accepted.", estimated, price, order.deliveryDate(), quote == null ? null : quote.validUntil()));
            } else if (amount.signum() <= 0) {
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "REJECT", "Estimated direct contribution is zero or negative.", estimated, price, order.deliveryDate(), quote == null ? null : quote.validUntil()));
            } else {
                dpInput.add(new OrderKnapsack.Candidate(order.id(), minutes, amount.movePointRight(2).longValueExact()));
                candidates.add(new Candidate(order.id(), quoteVersion, minutes, amount, "ELIGIBLE", "Accepted quotation and positive estimated contribution.", estimated, price, order.deliveryDate(), quote == null ? null : quote.validUntil()));
            }
        }
        var algorithm = new OrderKnapsack();
        var baseline = algorithm.sequential(dpInput, input.capacityMinutes());
        var result = sequentialModel ? baseline : algorithm.select(dpInput, input.capacityMinutes());
        var evaluations = new LinkedHashMap<List<Long>, Evaluation>();
        var primary = evaluate(sequentialModel ? "Sequential priority" : "Aggregate knapsack",
            result.orderIds(), priority, input, overrides, captured);
        evaluations.put(result.orderIds(), primary);
        if (!sequentialModel && primary.alternative().outcome() != Outcome.HEURISTIC_FEASIBLE && !result.orderIds().isEmpty()) {
            evaluateAlternative("Sequential priority", baseline.orderIds(), evaluations, priority, input, overrides, captured);
            result.orderIds().stream().limit(MAX_EVALUATIONS - 2).forEach(excluded -> {
                var reduced = dpInput.stream().filter(candidate -> candidate.orderId() != excluded).toList();
                var next = algorithm.select(reduced, input.capacityMinutes());
                evaluateAlternative("Knapsack without order #" + excluded, next.orderIds(),
                    evaluations, priority, input, overrides, captured);
            });
        }
        var adopted = evaluations.values().stream()
            .filter(trial -> trial.alternative().outcome() == Outcome.HEURISTIC_FEASIBLE)
            .max(Comparator.comparing(trial -> trial.alternative().economics().contribution())).orElse(primary);
        boolean feasible = adopted.alternative().outcome() == Outcome.HEURISTIC_FEASIBLE;
        var selected = feasible ? adopted.alternative().orderIds() : List.<Long>of();
        var recommendations = candidates.stream().map(candidate -> {
            if (!candidate.recommendation().equals("ELIGIBLE")) return candidate;
            boolean confirmed = selected.contains(candidate.orderId());
            boolean aggregateSelected = result.orderIds().contains(candidate.orderId());
            String reason = confirmed ? "Selected by " + adopted.alternative().strategy() + " and verified in the assessed window."
                : aggregateSelected ? "The aggregate selection failed an integrated check. See the evaluated order sets."
                : "Outside the selected set under the assessed capacity, contribution and feasibility checks.";
            return new Candidate(candidate.orderId(), candidate.quoteVersion(), candidate.minutes(), candidate.expectedContribution(),
                confirmed ? "ACCEPT" : "POSTPONE", reason, candidate.estimatedCost(), candidate.price(),
                candidate.deliveryDate(), candidate.validUntil());
        }).toList();
        return new Assessment(input, recommendations, result, baseline, feasible, adopted.alternative().issues(), adopted.schedule(),
            adopted.packing(), adopted.alternative().economics(), selected, evaluations.values().stream().map(Evaluation::alternative).toList(),
            sequentialModel ? 1 : MAX_EVALUATIONS);
    }

    private void evaluateAlternative(String strategy, List<Long> ids, Map<List<Long>, Evaluation> evaluations,
                                     List<ProductEnquiries.Detail> priority, Request input, Overrides overrides,
                                     DecisionInputs captured) {
        if (!ids.isEmpty() && !evaluations.containsKey(ids))
            evaluations.put(ids, evaluate(strategy, ids, priority, input, overrides, captured));
    }

    private Evaluation evaluate(String strategy, List<Long> ids, List<ProductEnquiries.Detail> priority,
                                Request input, Overrides overrides, DecisionInputs captured) {
        var chosen = priority.stream().filter(order -> ids.contains(order.id())).toList();
        var issues = new ArrayList<String>();
        var checks = new ArrayList<Check>();
        var placements = new ArrayList<SchedulingStrategy.Placement>();
        var packing = new ArrayList<RoutedProduction.PackedBar>();
        var materialCost = new HashMap<Long, BigDecimal>();
        if (!chosen.isEmpty()) {
            var requirements = new ArrayList<>(captured.committed());
            requirements.addAll(chosen);
            checkMaterials(input.kerfMm(), requirements, issues, checks, packing, materialCost, overrides.allowRemnants(), captured);
            checkSchedule(input, requirements, issues, checks, placements, overrides, captured);
        }
        Outcome outcome = chosen.isEmpty() ? Outcome.NO_ELIGIBLE_SELECTION
            : issues.isEmpty() ? Outcome.HEURISTIC_FEASIBLE
            : checks.stream().anyMatch(check -> check.status().equals("PROVEN_INFEASIBLE")) ? Outcome.PROVEN_INFEASIBLE
            : checks.stream().anyMatch(check -> check.status().equals("SEARCH_LIMIT")) ? Outcome.SEARCH_LIMIT : Outcome.UNKNOWN;
        var economics = outcome == Outcome.HEURISTIC_FEASIBLE ? valuePlacement(chosen, materialCost, overrides.materialMultiplier()) : null;
        return new Evaluation(new Alternative(strategy, ids, outcome, List.copyOf(issues), List.copyOf(checks), economics),
            List.copyOf(placements), List.copyOf(packing));
    }

    private void finding(List<String> issues, List<Check> checks, String stage, String subject, String status, String detail) {
        checks.add(new Check(stage, subject, status, detail));
        issues.add(subject + ". " + detail);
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
                store.requireOpenOrder(candidate.orderId());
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
                                List<Check> checks, List<RoutedProduction.PackedBar> packing, Map<Long, BigDecimal> materialCost,
                                boolean allowRemnants, DecisionInputs captured) {
        var demand = new LinkedHashMap<Material, List<StockCutting.Demand>>();
        long item = 0;
        var pieces = new HashMap<Long, RoutedProduction.Cut>();
        for (var order : group) for (var part : order.components()) {
            var key = Material.of(part);
            demand.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new StockCutting.Demand(++item, part.lengthMm(), (int) part.quantity()));
            pieces.put(item, new RoutedProduction.Cut(order.id(), part.code(), part.lengthMm(), (int) part.quantity()));
        }
        int minimumRemnant = captured.minimumRemnantMm();
        for (var entry : demand.entrySet()) {
            var key = entry.getKey();
            String subject = key.code() + " / " + key.grade() + " / " + key.profile();
            try {
                var stock = captured.stock().stream().filter(row -> row.material().equals(key)).findFirst().orElseThrow().units();
                var available = stock.stream().map(PricedStock::unit).filter(unit -> allowRemnants || !unit.remnant()).toList();
                var values = new HashMap<Long, BigDecimal>();
                stock.forEach(unit -> values.put(unit.unit().id(), unit.cost()));
                var result = new StockCutting().plan(available, entry.getValue(), kerf, StockCutting.Strategy.BEST_FIT);
                checks.add(new Check("MATERIAL", subject, result.searchStatus().name(), result.pieces() + " pieces fit "
                    + result.bars().size() + " of " + available.size() + " compatible units with " + kerf + " mm kerf per piece."));
                for (var bar : result.bars()) {
                    var cuts = bar.cuts().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(cut -> {
                        var piece = pieces.get(cut.getKey());
                        return new RoutedProduction.Cut(piece.orderId(), piece.component(), piece.length(), cut.getValue());
                    }).toList();
                    packing.add(new RoutedProduction.PackedBar(bar.stockId(), bar.remaining(), cuts));
                    int reusable = bar.remaining() >= minimumRemnant ? bar.remaining() : 0;
                    RoutedProduction.allocateMaterial(values.get(bar.stockId()), bar.stockLength(), reusable, cuts, materialCost);
                }
            } catch (StockCutting.SearchFailure failure) {
                String status = failure.status() == StockCutting.SearchStatus.PROVEN_INFEASIBLE
                    ? "PROVEN_INFEASIBLE" : "SEARCH_LIMIT";
                finding(issues, checks, "MATERIAL", subject, status, failure.getMessage());
            } catch (IllegalArgumentException limited) {
                finding(issues, checks, "MATERIAL", subject, "SEARCH_LIMIT", limited.getMessage());
            }
        }
    }

    private void checkSchedule(Request input, List<ProductEnquiries.Detail> group, List<String> issues,
                               List<Check> checks, List<SchedulingStrategy.Placement> placements, Overrides overrides, DecisionInputs captured) {
        if (group.stream().mapToLong(order -> order.operations().size()).sum() > MAX_ROUTED_OPERATIONS) {
            finding(issues, checks, "SCHEDULE", "Batch operations", "SEARCH_LIMIT",
                "The selection and existing product commitments exceed the 200-operation evaluation budget.");
            return;
        }
        boolean unsupportedRoute = false;
        for (var order : group) {
            String problem = RoutedOperationDependencies.problem(order.operations());
            if (problem != null) {
                finding(issues, checks, "SCHEDULE", "Order " + order.id(), "PROVEN_INFEASIBLE",
                    problem + " Use a corrected product revision.");
                unsupportedRoute = true;
            }
        }
        if (unsupportedRoute) return;
        var employees = new ArrayList<>(captured.employees());
        if (overrides.additionalShift() != null) {
            var shift = overrides.additionalShift();
            var resource = employees.stream().filter(employee -> employee.id()==shift.employeeId()).findFirst();
            if (resource.isPresent()) {
                var employee = resource.get();
                employees.add(new SchedulingStrategy.Employee(employee.id(),employee.skills(),shift.start(),shift.end(),List.of(),employee.leave()));
            } else finding(issues, checks, "SCHEDULE", "Additional shift", "PROVEN_INFEASIBLE",
                "The employee for the added shift is unavailable.");
        }
        var machines = captured.machines().stream()
            .filter(machine -> overrides.unavailableMachine()==null || machine.id()!=overrides.unavailableMachine()).toList();
        var bookings = new ArrayList<>(captured.bookings());
        var zone = ZoneId.of(captured.zone());
        var rules = new AvailabilityRules();
        var holidays = captured.holidays();
        record Step(ProductEnquiries.Detail order, ProductCatalogue.Operation operation) {
            String code() { return RoutedOperationDependencies.key(order.id(), operation.code()); }
            boolean cutting() { return RoutedOperationDependencies.cutting(operation); }
        }
        var route = group.stream().sorted(Comparator.comparing(ProductEnquiries.Detail::deliveryDate))
            .flatMap(order -> order.operations().stream().map(operation -> new Step(order, operation)))
            .sorted(Comparator.comparing(step -> !step.cutting())).toList();
        var batchCutting = RoutedOperationDependencies.cuttingKeys(group);
        Map<String, LocalDateTime> after = new HashMap<>();
        for (var step : route) {
            var order = step.order();
            var operation = step.operation();
            String code = step.code();
            var deadline = order.deliveryDate().plusDays(1).atStartOfDay();
            var end = deadline.isBefore(input.end()) ? deadline : input.end();
            var start = input.start();
            var dependencies = RoutedOperationDependencies.predecessors(order.id(), operation, batchCutting);
            if (!after.keySet().containsAll(dependencies)) {
                finding(issues, checks, "SCHEDULE", code, "UNKNOWN", "A predecessor has no verified slot.");
                continue;
            }
            for (String dependency : dependencies) {
                if (after.get(dependency).isAfter(start)) start = after.get(dependency);
            }
            long seconds = operation.minutesPerUnit() * 60L * order.quantity();
            if (seconds > MAX_OPERATION_SECONDS) {
                finding(issues, checks, "SCHEDULE", code, "SEARCH_LIMIT", "The operation exceeds the 24-hour scheduling limit.");
                continue;
            }
            if (!input.start().isBefore(end) || Duration.between(rules.resolve(input.start(), zone), rules.resolve(end, zone)).getSeconds() < seconds) {
                finding(issues, checks, "DEADLINE", code, "PROVEN_INFEASIBLE", "Operation duration cannot fit before the delivery cutoff.");
                continue;
            }
            if (!start.isBefore(end)) {
                finding(issues, checks, "DEADLINE", code, "UNKNOWN", "Placed predecessors leave no time before the delivery cutoff.");
                continue;
            }
            try {
                var proposal = new GreedyScheduler().schedule(new SchedulingStrategy.Input(start, end,
                    List.of(new SchedulingStrategy.Job(code, operation.skill(), seconds)), employees, machines, bookings, zone, holidays));
                if (proposal.assignments().isEmpty()) {
                    finding(issues, checks, "SCHEDULE", code, proposal.limitReached() ? "SEARCH_LIMIT" : "UNKNOWN",
                        proposal.unscheduled().getFirst().reason());
                    continue;
                }
                var slot = proposal.assignments().getFirst();
                placements.add(slot);
                checks.add(new Check("SCHEDULE", code, "GREEDY_FEASIBLE", "A verified slot finishes by " + end + "."));
                after.put(code, slot.end());
                bookings.add(new SchedulingStrategy.Booking(slot.employeeId(), slot.machineId(), slot.start(), slot.end()));
            } catch (IllegalArgumentException limited) {
                finding(issues, checks, "SCHEDULE", code, "SEARCH_LIMIT", limited.getMessage());
            }
        }
    }

    private Review read(long id) {
        long currentVersion = store.lock.version();
        var now = store.nowInstant();
        return one(store.jdbc.query("""
            SELECT planning_version,algorithm,proposed_by,approved_by,result_json FROM order_selection_reviews WHERE id=?
            """, (r, n) -> {
            long version = r.getLong(1);
            String approver = r.getString(4);
            var assessment = json.readValue(r.getString(5), Assessment.class);
            boolean stale = approver == null && (version != currentVersion ||
                assessment.schedule().stream().anyMatch(slot -> time.instant(slot.start()).isBefore(now)));
            return new Review(id, version, r.getString(2), r.getString(3), approver, assessment, stale);
        }, id), "Order selection review");
    }

    private com.forgeflow.auth.FactoryAccess.Actor authorizeRead(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales"));
        return actor;
    }

    private void authorize(String username) {
        var actor = store.access.actor(username);
        actor.require(actor.manager());
    }
}
