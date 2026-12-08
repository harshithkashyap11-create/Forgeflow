package com.forgeflow.factory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class FactorySandbox {
    record Input(String name, OrderSelection.Request baseline, BigDecimal materialPriceMultiplier, Boolean allowRemnants,
                 Long unavailableMachine, OrderSelection.Shift additionalShift, ProductEnquiries.Hypothetical newOrder) {}
    record Alternative(String strategy, int minutesBudget, OrderSelection.Assessment assessment) {}
    record Report(Input assumptions, OrderSelection.Assessment baseline, List<Alternative> alternatives,
                  Integer bestFeasible, Long contributionDifferenceCents, String status, String limitations) {}
    record Scenario(long id,String name,long planningVersion,String creator,Report report) {}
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
            SELECT name,planning_version,created_by,result_json FROM factory_scenarios WHERE id=?
            """,(r,n)->new Scenario(id,r.getString(1),r.getLong(2),r.getString(3),json.readValue(r.getString(4),Report.class)),id),
            "Factory scenario");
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
        var overrides = new OrderSelection.Overrides(multiplier,!Boolean.FALSE.equals(input.allowRemnants()),
            input.unavailableMachine(),input.additionalShift(),input.newOrder());
        var original = selection.assess(input.baseline(),OrderSelection.Overrides.baseline(),false);
        var alternatives = new ArrayList<Alternative>();
        int limit=input.baseline().capacityMinutes();
        var budgets=List.of(limit,Math.max(1,limit*3/4),Math.max(1,limit/2),Math.max(1,limit/4)).stream().distinct().toList();
        for (int budget:budgets) {
            var settings=new OrderSelection.Request(input.baseline().priority(),budget,input.baseline().kerfMm(),
                input.baseline().start(),input.baseline().end());
            alternatives.add(new Alternative("0/1 knapsack",budget,selection.assess(settings,overrides,false)));
        }
        alternatives.add(new Alternative("Sequential",limit,selection.assess(input.baseline(),overrides,true)));
        Integer best = java.util.stream.IntStream.range(0,alternatives.size()).boxed()
            .filter(i->alternatives.get(i).assessment().feasible())
            .max(Comparator.comparing(i -> alternatives.get(i).assessment().economics().contribution())).orElse(null);
        Long difference = best!=null && original.feasible() ? alternatives.get(best).assessment().economics().contribution()
            .subtract(original.economics().contribution()).movePointRight(2).longValueExact() : null;
        var report = new Report(input,original,List.copyOf(alternatives),best,difference,
            best==null ? "NO_VERIFIED_FEASIBLE_CANDIDATE" : "BEST_VERIFIED_FEASIBLE_CANDIDATE",
            "Search covers up to four minutes budgets and one sequential candidate. Resource placement is greedy and packing may hit a search bound. Additional shift repeats within this window. No global optimum is established.");
        String payload=json.writeValueAsString(report);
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
            return new Scenario(id,name,version,user,report);
        });
    }

    private void authorize(String user) {
        var actor=store.access.actor(user);
        actor.require(actor.manager() || actor.executive());
    }
}
