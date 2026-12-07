package com.forgeflow.algorithms;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ExactCuttingTest {
    @Test void agreesWithIndependentEnumeration() {
        Random random = new Random(71821);
        for (int sample = 0; sample < 80; sample++) {
            int[] sizes = new int[1 + random.nextInt(8)];
            for (int i = 0; i < sizes.length; i++) sizes[i] = 1 + random.nextInt(9);
            var demand = java.util.stream.IntStream.range(0, sizes.length)
                .mapToObj(i -> new CuttingStrategy.Demand("p" + i, sizes[i], 1)).toList();
            var result = new ExactCutting().solve(10, 1, demand, 1_000_000);
            assertThat(result.optimal()).isTrue();
            assertThat(result.plan().barsUsed()).isEqualTo(reference(sizes, 0, new int[sizes.length], 0));
        }
    }
    private int reference(int[] sizes, int i, int[] remaining, int count) {
        if (i == sizes.length) return count;
        int best = sizes.length;
        for (int b = 0; b < count; b++) if (remaining[b] >= sizes[i] + 1) {
            remaining[b] -= sizes[i] + 1;
            best = Math.min(best, reference(sizes, i + 1, remaining, count));
            remaining[b] += sizes[i] + 1;
        }
        remaining[count] = 10 - sizes[i] - 1;
        return Math.min(best, reference(sizes, i + 1, remaining, count + 1));
    }
    @Test void reportsLimitsWithoutClaimingOptimality() {
        var input = List.of(new CuttingStrategy.Demand("a", 4, 4), new CuttingStrategy.Demand("b", 5, 4));
        var result = new ExactCutting().solve(10, 0, input, 1);
        assertThat(result.optimal()).isFalse();
        assertThat(result.plan().pieceCount()).isEqualTo(8);
        assertThatIllegalArgumentException().isThrownBy(() -> new ExactCutting().solve(10, 0,
            List.of(new CuttingStrategy.Demand("a", 1, 21)), 100));
    }
    @Test void validatesKerfAndQuantities() {
        var result = new ExactCutting().solve(10, 1, List.of(new CuttingStrategy.Demand("x", 4, 3)), 10000);
        assertThat(result.optimal()).isTrue();
        assertThat(result.plan().barsUsed()).isEqualTo(2);
        assertThat(result.plan().kerfLossMm()).isEqualTo(3);
        assertThat(result.plan().unusedLengthMm()).isEqualTo(5);
    }
}
