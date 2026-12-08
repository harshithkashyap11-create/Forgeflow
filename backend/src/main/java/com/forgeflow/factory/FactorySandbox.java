package com.forgeflow.factory;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class FactorySandbox {
    record Input(String name, OrderSelection.Request baseline, BigDecimal materialPriceMultiplier, Boolean allowRemnants,
                 Long unavailableMachine, OrderSelection.Shift additionalShift, ProductEnquiries.Hypothetical newOrder) {}
    record Alternative(String strategy, int minutesBudget, OrderSelection.Assessment assessment) {}
    record Report(Input assumptions, OrderSelection.Assessment baseline, List<Alternative> alternatives,
                  Integer bestFeasible, Long contributionDifferenceCents, String status, String limitations, String currency) {}
    record SnapshotMetadata(String policyVersion, Instant capturedAt) {}
    record Scenario(long id,String name,long planningVersion,String creator,Report report,SnapshotMetadata snapshot) {}
    record Replay(String status, String detail, Report recomputed) {}
    private record Snapshot(int format, String zoneRules, String lengthUnit, String durationUnit, Input assumptions,
                            OrderSelection.DecisionLimits limits, OrderSelection.DecisionInputs captured) {
        boolean complete() {
            return zoneRules != null && lengthUnit != null && durationUnit != null && assumptions != null
                && assumptions.baseline() != null && assumptions.baseline().priority() != null
                && assumptions.baseline().start() != null && assumptions.baseline().end() != null
                && captured != null && captured.complete()
                && assumptions.baseline().priority().equals(captured.priority().stream().map(ProductEnquiries.Detail::id).toList())
                && (assumptions.newOrder() == null || captured.hypothetical() != null);
        }
    }
    private static final String REPLAY_POLICY = "factory-selection-v1";
    private static final int SNAPSHOT_FORMAT = 1;
    record Summary(long id,String name,long planningVersion,String creator) {}

    private final FactoryStore store;
    private final OrderSelection selection;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    FactorySandbox(FactoryStore store,OrderSelection selection,ObjectMapper json,
                   org.springframework.transaction.PlatformTransactionManager manager) {
        this.store=store;
        this.selection=selection;
        this.json=json;
        this.tx=new TransactionTemplate(manager);
    }

    List<Summary> list(String user) {
        authorize(user);
        return store.jdbc.query("""
            SELECT id,name,planning_version,created_by FROM factory_scenarios ORDER BY id DESC FETCH FIRST 30 ROWS ONLY
            """,(r,n)->new Summary(r.getLong(1),r.getString(2),r.getLong(3),r.getString(4)));
    }

    Scenario view(String user,long id) {
        authorize(user);
        return one(store.jdbc.query("""
            SELECT s.name,s.planning_version,s.created_by,s.result_json,i.policy_version,i.captured_epoch
            FROM factory_scenarios s LEFT JOIN factory_scenario_inputs i ON i.scenario_id=s.id WHERE s.id=?
            """,(r,n) -> {
            String policy = r.getString(5);
            var metadata = policy == null ? null : new SnapshotMetadata(policy, Instant.ofEpochSecond(r.getLong(6)));
            return new Scenario(id,r.getString(1),r.getLong(2),r.getString(3),json.readValue(r.getString(4),Report.class),metadata);
        },id), "Factory scenario");
    }

    @Transactional(readOnly = true)
    public Replay replay(String user, long id) {
        var saved = view(user, id);
        if (saved.snapshot() == null) return new Replay("UNAVAILABLE", "This historical scenario has no captured inputs.", null);
        if (!REPLAY_POLICY.equals(saved.snapshot().policyVersion()))
            return new Replay("INCOMPATIBLE", "The saved decision policy is unavailable in this application version.", null);
        String source = store.jdbc.queryForObject("SELECT input_json FROM factory_scenario_inputs WHERE scenario_id=?", String.class, id);
        Snapshot snapshot;
        try {
            snapshot = json.readValue(source, Snapshot.class);
        } catch (JacksonException invalid) {
            return new Replay("UNAVAILABLE", "The saved inputs could not be read.", null);
        }
        if (snapshot == null || !snapshot.complete() || snapshot.limits() == null)
            return new Replay("UNAVAILABLE", "The saved inputs are incomplete.", null);
        String availableRules;
        try {
            availableRules = zoneRules(snapshot.captured().zone());
        } catch (DateTimeException unavailable) {
            return new Replay("INCOMPATIBLE", "The saved factory time zone is unavailable.", null);
        }
        if (snapshot.format() != SNAPSHOT_FORMAT || !OrderSelection.limits().equals(snapshot.limits())
            || !snapshot.zoneRules().equals(availableRules) || !snapshot.lengthUnit().equals("mm")
            || !snapshot.durationUnit().equals("s"))
            return new Replay("INCOMPATIBLE", "The saved input format, time-zone rules, units or decision limits are unavailable.", null);
        Report result;
        try {
            result = compute(snapshot.assumptions(), snapshot.captured());
        } catch (IllegalArgumentException | java.util.NoSuchElementException invalid) {
            return new Replay("UNAVAILABLE", "The saved inputs are incomplete or invalid for this policy.", null);
        }
        if (Thread.currentThread().isInterrupted())
            return new Replay("INTERRUPTED", "Replay was interrupted. Retry to compare complete results.", null);
        boolean matches = json.valueToTree(result).equals(json.valueToTree(saved.report()));
        return new Replay(matches ? "MATCH" : "DIFFERENT",
            matches ? "Recomputed results match the saved decision." : "Recomputed results differ from the saved decision.", result);
    }

    Scenario run(String user,Input input) {
        authorize(user);
        String name = text(input.name(),100,"a scenario name");
        selection.validate(input.baseline());
        if (input.baseline().priority().isEmpty() && input.newOrder()==null)
            throw new IllegalArgumentException("Select existing order candidates or enter a hypothetical new order.");
        var multiplier = input.materialPriceMultiplier()==null ? BigDecimal.ONE : input.materialPriceMultiplier();
        if (multiplier.compareTo(new BigDecimal("0.10"))<0 || multiplier.compareTo(BigDecimal.TEN)>0 || multiplier.scale()>4)
            throw new IllegalArgumentException("Enter a material price multiplier from 0.10 to 10 with at most four decimals.");
        if (input.additionalShift()!=null && (input.additionalShift().employeeId()<=0 || input.additionalShift().start()==null ||
            input.additionalShift().end()==null || input.additionalShift().start().equals(input.additionalShift().end())))
            throw new IllegalArgumentException("An extra shift needs an employee and distinct start and end times.");
        long version=store.lock.version();
        if (input.unavailableMachine()!=null && store.jdbc.queryForObject("SELECT COUNT(*) FROM machines WHERE id=?",Integer.class,
            input.unavailableMachine())==0) throw new IllegalArgumentException("Choose an existing unavailable machine.");
        var captured = selection.capture(input.baseline(), input.newOrder());
        var snapshot = new Snapshot(SNAPSHOT_FORMAT, zoneRules(captured.zone()), "mm", "s", input, OrderSelection.limits(), captured);
        var report = compute(input, captured);
        state(!Thread.currentThread().isInterrupted(), "The scenario comparison was interrupted. Run it again.");
        String payload = json.writeValueAsString(report);
        String snapshotJson = json.writeValueAsString(snapshot);
        return tx.execute(status->{
            store.lock.lockFactory();
            authorize(user);
            state(version==store.lock.version(),"Factory planning changed during the comparison. Run the scenario again.");
            long id=store.jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_scenarios",Long.class);
            store.jdbc.update(connection->{
                var statement=connection.prepareStatement("""
                    INSERT INTO factory_scenarios (id,name,planning_version,created_by,created_epoch,result_json) VALUES (?,?,?,?,?,?)
                    """);
                statement.setLong(1,id); statement.setString(2,name); statement.setLong(3,version); statement.setString(4,user);
                statement.setLong(5,store.nowInstant().getEpochSecond());
                statement.setCharacterStream(6,new java.io.StringReader(payload),payload.length());
                return statement;
            });
            store.jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                    INSERT INTO factory_scenario_inputs (scenario_id,policy_version,captured_epoch,input_json) VALUES (?,?,?,?)
                    """);
                statement.setLong(1,id);
                statement.setString(2,REPLAY_POLICY);
                statement.setLong(3,captured.capturedAt().getEpochSecond());
                statement.setCharacterStream(4,new java.io.StringReader(snapshotJson),snapshotJson.length());
                return statement;
            });
            return new Scenario(id,name,version,user,report,
                new SnapshotMetadata(REPLAY_POLICY, Instant.ofEpochSecond(captured.capturedAt().getEpochSecond())));
        });
    }

    private Report compute(Input input, OrderSelection.DecisionInputs captured) {
        var multiplier = input.materialPriceMultiplier()==null ? BigDecimal.ONE : input.materialPriceMultiplier();
        var overrides = new OrderSelection.Overrides(multiplier,!Boolean.FALSE.equals(input.allowRemnants()),
            input.unavailableMachine(),input.additionalShift(),input.newOrder());
        var original = selection.assess(input.baseline(),OrderSelection.Overrides.baseline(),false,captured);
        var alternatives = new ArrayList<Alternative>();
        int limit=input.baseline().capacityMinutes();
        var budgets=List.of(limit,Math.max(1,limit*3/4),Math.max(1,limit/2),Math.max(1,limit/4)).stream().distinct().toList();
        for (int budget:budgets) {
            var settings=new OrderSelection.Request(input.baseline().priority(),budget,input.baseline().kerfMm(),
                input.baseline().start(),input.baseline().end());
            alternatives.add(new Alternative("0/1 knapsack",budget,selection.assess(settings,overrides,false,captured)));
        }
        alternatives.add(new Alternative("Sequential",limit,selection.assess(input.baseline(),overrides,true,captured)));
        Integer best = java.util.stream.IntStream.range(0,alternatives.size()).boxed()
            .filter(i->alternatives.get(i).assessment().feasible())
            .max(Comparator.comparing(i -> alternatives.get(i).assessment().economics().contribution())).orElse(null);
        Long difference = best!=null && original.feasible() ? alternatives.get(best).assessment().economics().contribution()
            .subtract(original.economics().contribution()).movePointRight(2).longValueExact() : null;
        return new Report(input,original,List.copyOf(alternatives),best,difference,
            best==null ? "NO_VERIFIED_FEASIBLE_CANDIDATE" : "BEST_VERIFIED_FEASIBLE_CANDIDATE",
            "Search considers up to four minutes budgets and one sequential baseline. Each knapsack evaluation can check bounded alternative sets. An additional shift repeats within the window. A feasible result gives a usable placement under the captured assumptions.", captured.currency());
    }

    private String zoneRules(String name) {
        var zone = ZoneId.of(name);
        return zone.getRules().isFixedOffset() ? "fixed" : ZoneRulesProvider.getVersions(zone.getId()).lastKey();
    }

    private void authorize(String user) {
        var actor=store.access.actor(user);
        actor.require(actor.manager() || actor.executive());
    }
}
