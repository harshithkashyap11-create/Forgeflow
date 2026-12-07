package com.forgeflow.algorithms;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;

/** Maximizes contribution for indivisible orders subject to one aggregate minutes budget. */
public final class OrderKnapsack {
    public record Candidate(long orderId, int minutes, long contributionCents) {}
    public record Result(List<Long> orderIds, int minutes, long contributionCents) {}

    public Result select(List<Candidate> input, int capacity) {
        validate(input, capacity);
        long[] best = new long[capacity + 1];
        BitSet[] take = new BitSet[input.size()];
        for (int index = 0; index < input.size(); index++) {
            Candidate item = input.get(index);
            BitSet row = new BitSet(capacity + 1);
            take[index] = row;
            for (int remaining = capacity; remaining >= item.minutes(); remaining--) {
                long withItem = best[remaining - item.minutes()] + item.contributionCents();
                if (withItem > best[remaining]) {
                    best[remaining] = withItem;
                    row.set(remaining);
                }
            }
        }
        var selected = new ArrayList<Long>();
        int remaining = capacity;
        for (int index = input.size() - 1; index >= 0; index--) {
            Candidate item = input.get(index);
            if (take[index].get(remaining)) {
                selected.add(item.orderId());
                remaining -= item.minutes();
            }
        }
        return new Result(List.copyOf(selected.reversed()), capacity - remaining, best[capacity]);
    }

    public Result sequential(List<Candidate> input, int capacity) {
        validate(input, capacity);
        var selected = new ArrayList<Long>();
        int used = 0;
        long value = 0;
        for (Candidate item : input) {
            if (item.minutes() <= capacity - used && item.contributionCents() > 0) {
                selected.add(item.orderId());
                used += item.minutes();
                value += item.contributionCents();
            }
        }
        return new Result(List.copyOf(selected), used, value);
    }

    private void validate(List<Candidate> input, int capacity) {
        if (input == null || input.size() > 200 || capacity < 0 || capacity > 10_080)
            throw new IllegalArgumentException("Use up to 200 orders and a budget of 0–10,080 minutes.");
        var identifiers = new HashSet<Long>();
        for (Candidate item : input) {
            if (item == null || item.minutes() < 1 || item.contributionCents() < 0 ||
                item.contributionCents() > Long.MAX_VALUE / 200 || !identifiers.add(item.orderId()))
                throw new IllegalArgumentException("Candidates need distinct orders, positive minutes and nonnegative contributions.");
        }
    }
}
