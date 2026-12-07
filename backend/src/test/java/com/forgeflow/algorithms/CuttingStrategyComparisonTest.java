package com.forgeflow.algorithms;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class CuttingStrategyComparisonTest {
    @Test
    void identicalDemandShowsWhereBestFitUsesFewerBars() {
        var lengths = List.of(50, 65, 95, 125, 160, 185, 310, 430, 450, 455);
        var demand = IntStream.range(0, lengths.size())
            .mapToObj(i -> new CuttingStrategy.Demand("ORDER-" + i, lengths.get(i), 1)).toList();
        var first = new GreedyCutting().plan(600, 3, demand);
        var best = new BestFitCutting().plan(600, 3, demand);
        assertThat(first.barsUsed()).isEqualTo(5);
        assertThat(best.barsUsed()).isEqualTo(4);
        assertThat(first.unusedLengthMm()).isEqualTo(645);
        assertThat(best.unusedLengthMm()).isEqualTo(45);
        assertThat(first.utilizationPercent()).isEqualByComparingTo("77.50");
        assertThat(best.utilizationPercent()).isEqualByComparingTo("96.88");
        assertThat(first.kerfLossMm()).isEqualTo(30).isEqualTo(best.kerfLossMm());
        assertThat(first.pieceCount()).isEqualTo(10).isEqualTo(best.pieceCount());
    }

    @Test
    void finiteInventoryPrefersValidRemnantsAndReconcilesEveryMillimetre() {
        var cutter = new StockCutting();
        var stock = List.of(new StockCutting.Unit(10, 303, true), new StockCutting.Unit(11, 600, false),
            new StockCutting.Unit(12, 301, true));
        var demand = List.of(new StockCutting.Demand(1, 300, 2));
        for (var strategy : StockCutting.Strategy.values()) {
            var result = cutter.plan(stock, demand, 3, strategy);
            assertThat(result.bars()).extracting(StockCutting.Bar::stockId).containsExactly(10L, 11L);
            assertThat(result.inputMm()).isEqualTo(903);
            assertThat(result.finishedMm()).isEqualTo(600);
            assertThat(result.kerfMm()).isEqualTo(6);
            assertThat(result.remainingMm()).isEqualTo(297);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> cutter.plan(stock.subList(2, 3), demand, 3,
            StockCutting.Strategy.FIRST_FIT));
    }
}
