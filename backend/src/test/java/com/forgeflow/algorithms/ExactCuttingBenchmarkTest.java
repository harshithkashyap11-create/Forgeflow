package com.forgeflow.algorithms;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ExactCuttingBenchmarkTest {
    @Test void fixedAndSeededCases() {
        var cases = new ArrayList<List<CuttingStrategy.Demand>>();
        int[] fixed = {50, 65, 95, 125, 160, 185, 310, 430, 450, 455};
        cases.add(rows(fixed));
        var random = new Random(71821);
        for (int c = 0; c < 5; c++) {
            int[] lengths = new int[12];
            for (int i = 0; i < lengths.length; i++) lengths[i] = 50 + random.nextInt(451);
            cases.add(rows(lengths));
        }
        for (int i = 0; i < cases.size(); i++) {
            var demand = cases.get(i);
            var f = new GreedyCutting().plan(600, 3, demand);
            var b = new BestFitCutting().plan(600, 3, demand);
            var e = new ExactCutting().solve(600, 3, demand, 1_000_000);
            assertThat(e.optimal()).isTrue();
            assertThat(e.plan().barsUsed()).isLessThanOrEqualTo(Math.min(f.barsUsed(), b.barsUsed()));
            System.out.printf("case=%d pieces=%s lower=%d FFD=%d BFD=%d exact=%d finished=%d kerf=%d remaining=%d utilization=%s nodes=%d%n",
                i, demand.stream().map(CuttingStrategy.Demand::lengthMm).toList(), e.lowerBound(), f.barsUsed(), b.barsUsed(), e.plan().barsUsed(),
                demand.stream().mapToInt(CuttingStrategy.Demand::lengthMm).sum(), e.plan().kerfLossMm(), e.plan().unusedLengthMm(), e.plan().utilizationPercent(), e.nodes());
        }
    }
    private List<CuttingStrategy.Demand> rows(int[] lengths) {
        var rows = new ArrayList<CuttingStrategy.Demand>();
        for (int i = 0; i < lengths.length; i++) rows.add(new CuttingStrategy.Demand("p" + i, lengths[i], 1));
        return rows;
    }
}
