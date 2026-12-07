package com.forgeflow.algorithms;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderKnapsackTest {
    @Test void matchesIndependentExhaustiveSubsets() {
        var random = new Random(27);
        for (int trial = 0; trial < 80; trial++) {
            int capacity = 1 + random.nextInt(20);
            List<OrderKnapsack.Candidate> input = new ArrayList<>();
            for (int i = 0; i < 9; i++) input.add(new OrderKnapsack.Candidate(i + 1, 1 + random.nextInt(12), random.nextInt(500)));
            long optimum = 0;
            for (int mask = 0; mask < 1 << input.size(); mask++) {
                int weight = 0;
                long value = 0;
                for (int i = 0; i < input.size(); i++) if ((mask & (1 << i)) != 0) {
                    weight += input.get(i).minutes();
                    value += input.get(i).contributionCents();
                }
                if (weight <= capacity) optimum = Math.max(optimum, value);
            }
            var actual = new OrderKnapsack().select(input, capacity);
            assertThat(actual.contributionCents()).isEqualTo(optimum);
            assertThat(actual.minutes()).isLessThanOrEqualTo(capacity);
            assertThat(actual.orderIds()).doesNotHaveDuplicates();
            var selected = input.stream().filter(candidate -> actual.orderIds().contains(candidate.orderId())).toList();
            assertThat(selected.stream().mapToLong(OrderKnapsack.Candidate::contributionCents).sum()).isEqualTo(optimum);
            assertThat(selected.stream().mapToInt(OrderKnapsack.Candidate::minutes).sum()).isEqualTo(actual.minutes());
        }
    }

    @Test void reconstructsCombinationThatBeatsSequentialAcceptance() {
        var candidates = List.of(new OrderKnapsack.Candidate(1, 6, 12),
            new OrderKnapsack.Candidate(2, 5, 11), new OrderKnapsack.Candidate(3, 5, 11));
        var planner = new OrderKnapsack();
        assertThat(planner.select(candidates, 10).orderIds()).containsExactly(2L, 3L);
        assertThat(planner.sequential(candidates, 10).orderIds()).containsExactly(1L);
    }
}
