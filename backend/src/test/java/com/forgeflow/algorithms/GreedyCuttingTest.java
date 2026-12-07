package com.forgeflow.algorithms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;

class GreedyCuttingTest {
    private final CuttingStrategy strategy = new GreedyCutting();

    @Test
    void combinesCompatibleOrdersAndAccountsForEveryMillimetre() {
        var result = strategy.plan(6000, 3, List.of(
                new CuttingStrategy.Demand("CUT-1042", 3400, 3),
                new CuttingStrategy.Demand("CUT-1048", 2500, 3)));

        assertThat(result.barsUsed()).isEqualTo(3);
        assertThat(result.pieceCount()).isEqualTo(6);
        assertThat(result.kerfLossMm()).isEqualTo(18);
        assertThat(result.unusedLengthMm()).isEqualTo(282);
        assertThat(result.bars()).allSatisfy(bar -> {
            assertThat(bar.usedLengthMm()).isEqualTo(5906);
            assertThat(bar.remainingLengthMm()).isEqualTo(94);
            assertThat(bar.pieces()).containsExactly(
                    new CuttingStrategy.Piece("CUT-1042", 3400),
                    new CuttingStrategy.Piece("CUT-1048", 2500));
        });
    }

    @Test
    void rejectsAPieceWhenItsKerfExceedsStockCapacity() {
        var demand = List.of(new CuttingStrategy.Demand("CUT-1042", 6000, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> strategy.plan(6000, 3, demand));
    }

    @Test
    void usesAnEarlierBarWhenTheMostRecentlyOpenedBarCannotFitAPiece() {
        var result = strategy.plan(10, 0, List.of(
                new CuttingStrategy.Demand("A", 6, 1),
                new CuttingStrategy.Demand("B", 5, 2),
                new CuttingStrategy.Demand("A", 4, 1)));
        assertThat(result.barsUsed()).isEqualTo(2);
        assertThat(result.bars().getFirst().pieces()).extracting(CuttingStrategy.Piece::lengthMm)
                .containsExactly(6, 4);
    }
}
