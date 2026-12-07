package com.forgeflow.algorithms;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.*;

class FiniteStockCuttingTest {
    private static final List<StockCutting.Unit> TWO_BARS = List.of(
        new StockCutting.Unit(1, 10, false), new StockCutting.Unit(2, 10, false));

    @ParameterizedTest
    @EnumSource(StockCutting.Strategy.class)
    void findsFeasibleTwoBarPackingMissedByGreedy(StockCutting.Strategy strategy) {
        var lengths = List.of(new StockCutting.Demand(1, 6, 1), new StockCutting.Demand(2, 5, 1),
            new StockCutting.Demand(3, 3, 1), new StockCutting.Demand(4, 2, 3));
        var plan = new StockCutting().plan(TWO_BARS, lengths, 0, strategy);
        assertThat(plan.bars()).hasSize(2);
        assertThat(plan.bars()).allSatisfy(bar -> assertThat(bar.remaining()).isZero());
        assertThat(plan.pieces()).isEqualTo(6);
    }
}
