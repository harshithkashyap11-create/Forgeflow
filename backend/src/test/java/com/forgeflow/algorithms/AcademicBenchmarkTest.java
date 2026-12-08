package com.forgeflow.algorithms;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AcademicBenchmarkTest {
    @Test void comparesOrderSelectionOnSeededDemand() {
        var random=new Random(1816);
        var candidates=IntStream.rangeClosed(1,100).mapToObj(i ->
            new OrderKnapsack.Candidate(i,5+random.nextInt(55),500+random.nextInt(4900))).toList();
        var solver=new OrderKnapsack();
        var original=measure("selection-sequential",()->solver.sequential(candidates,480));
        var selected=measure("selection-knapsack",()->solver.select(candidates,480));
        System.out.printf("orders=100 minutes=480 sequential=%d knapsack=%d used=%d%n",
            original.contributionCents(),selected.contributionCents(),selected.minutes());
        assertThat(selected.contributionCents()).isGreaterThan(original.contributionCents());
    }

    @Test void comparesOrderGroupingAndRemnantUse() {
        var a=List.of(new CuttingStrategy.Demand("A",2800,3));
        var b=List.of(new CuttingStrategy.Demand("B",3100,3));
        var solver=new GreedyCutting();
        int separate=measure("cutting-independent",()->solver.plan(6000,3,a).barsUsed()+solver.plan(6000,3,b).barsUsed());
        var combined=measure("cutting-cross-order",()->solver.plan(6000,3,List.of(a.getFirst(),b.getFirst())));
        assertThat(combined.barsUsed()).isLessThan(separate);
        var finite=new StockCutting();
        var stock=List.of(new StockCutting.Unit(1,3003,true),new StockCutting.Unit(2,6000,false),new StockCutting.Unit(3,6000,false),new StockCutting.Unit(4,6000,false));
        var demand=List.of(new StockCutting.Demand(1,3000,3));
        var newStock=measure("cutting-new-stock",()->finite.plan(stock.subList(1,4),demand,3,StockCutting.Strategy.BEST_FIT));
        var remnants=measure("cutting-with-remnant",()->finite.plan(stock,demand,3,StockCutting.Strategy.BEST_FIT));
        System.out.printf("cross_order_pieces=%d independent_bars=%d combined_bars=%d new_only_mm=%d remnant_aware_mm=%d%n",
            combined.pieceCount(),separate,combined.barsUsed(),newStock.inputMm(),remnants.inputMm());
        assertThat(remnants.inputMm()).isLessThan(newStock.inputMm());
    }

    @Test void comparesSerialWithResourceAwarePlacement() {
        var start=LocalDateTime.of(2036,1,7,9,0);
        var jobs=IntStream.rangeClosed(1,4).mapToObj(i->new SchedulingStrategy.Job("CASE-"+i,"CUTTING",3600)).toList();
        var employees=List.of(new SchedulingStrategy.Employee(1,"CUTTING",LocalTime.of(9,0),LocalTime.of(11,0)),
            new SchedulingStrategy.Employee(2,"CUTTING",LocalTime.of(9,0),LocalTime.of(11,0)));
        var machines=List.of(new SchedulingStrategy.Machine(1,"CUTTING"),new SchedulingStrategy.Machine(2,"CUTTING"));
        int serial=measure("scheduling-sequential-one-pair", ()->Math.min(jobs.size(), 2*3600/(int)jobs.getFirst().durationSeconds()));
        var parallel=measure("scheduling-resource-aware",()->new GreedyScheduler().schedule(
            new SchedulingStrategy.Input(start,start.plusHours(2),jobs,employees,machines,List.of())));
        System.out.printf("jobs=%d sequential_placed=%d resource_aware_placed=%d%n", jobs.size(),serial,parallel.assignments().size());
        assertThat(parallel.assignments()).hasSize(4);
        assertThat(parallel.unscheduled()).isEmpty();
    }

    @Test void comparesTargetedWithFullScheduleRegeneration() {
        var start=LocalDateTime.of(2036,1,7,9,0);
        var first=new SchedulingStrategy.Job("A-UNCHANGED","CUTTING",3600);
        var second=new SchedulingStrategy.Job("B-OUTAGE","CUTTING",3600);
        var employees=List.of(new SchedulingStrategy.Employee(1,"CUTTING",LocalTime.of(9,0),LocalTime.of(12,0)),
            new SchedulingStrategy.Employee(2,"CUTTING",LocalTime.of(9,0),LocalTime.of(12,0)));
        var available=List.of(new SchedulingStrategy.Machine(2,"CUTTING"));
        var held=new SchedulingStrategy.Booking(1,2,start.plusHours(1),start.plusHours(2));
        var full=measure("repair-full-regeneration",()->new GreedyScheduler().schedule(
            new SchedulingStrategy.Input(start,start.plusHours(3),List.of(first,second),employees,available,List.of())));
        var targeted=measure("repair-targeted",()->new GreedyScheduler().schedule(
            new SchedulingStrategy.Input(start,start.plusHours(3),List.of(second),employees,available,List.of(held))));
        assertThat(full.assignments()).hasSize(2);
        assertThat(full.assignments().getFirst().start()).isNotEqualTo(held.start());
        assertThat(targeted.assignments()).hasSize(1);
        assertThat(targeted.assignments().getFirst().end()).isEqualTo(held.start());
        System.out.println("repair_fixture_jobs=2 full_changed=2 targeted_changed=1 both_feasible=true");
    }

    private <T> T measure(String name,Supplier<T> work) {
        T result=work.get();
        for (int i=0;i<10;i++) work.get();
        var times=new long[21];
        for (int i=0;i<times.length;i++) {
            long before=System.nanoTime();
            result=work.get();
            times[i]=System.nanoTime()-before;
        }
        Arrays.sort(times);
        System.out.printf("%s median_us=%.3f trials=%d%n",name,times[10]/1000.0,times.length);
        return result;
    }
}
