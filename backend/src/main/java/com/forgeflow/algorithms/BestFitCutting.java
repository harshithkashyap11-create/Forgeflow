package com.forgeflow.algorithms;

import java.util.List;

/** Best fit decreasing, sharing input checks and plan reconciliation with the baseline. */
public final class BestFitCutting implements CuttingStrategy {
    private final GreedyCutting packing = new GreedyCutting(true);

    @Override
    public Plan plan(int stockLengthMm, int kerfMm, List<Demand> demands) {
        return packing.plan(stockLengthMm, kerfMm, demands);
    }
}
