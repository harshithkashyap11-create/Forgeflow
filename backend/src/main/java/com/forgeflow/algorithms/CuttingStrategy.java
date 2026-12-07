package com.forgeflow.algorithms;

import java.math.BigDecimal;
import java.util.List;

public interface CuttingStrategy {
    Plan plan(int stockLengthMm, int kerfMm, List<Demand> demands);

    record Demand(String orderReference, int lengthMm, int quantity) {}

    record Piece(String orderReference, int lengthMm) {}

    record Bar(List<Piece> pieces, int usedLengthMm, int remainingLengthMm) {}

    record Plan(int stockLengthMm, int kerfMm, List<Bar> bars, int pieceCount, int barsUsed,
                long kerfLossMm, long unusedLengthMm, BigDecimal utilizationPercent) {}
}
