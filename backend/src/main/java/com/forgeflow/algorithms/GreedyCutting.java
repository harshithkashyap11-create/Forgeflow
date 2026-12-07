package com.forgeflow.algorithms;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class GreedyCutting implements CuttingStrategy {
    private static final int MAX_STOCK_LENGTH_MM = 1_000_000;
    private static final int MAX_DEMAND_ROWS = 200;
    private static final int MAX_PIECES = 2_000;

    private final boolean bestFit;

    public GreedyCutting() { this(false); }

    GreedyCutting(boolean bestFit) { this.bestFit = bestFit; }

    @Override
    public Plan plan(int stockLengthMm, int kerfMm, List<Demand> demands) {
        if (stockLengthMm < 1 || stockLengthMm > MAX_STOCK_LENGTH_MM
                || kerfMm < 0 || kerfMm >= stockLengthMm) {
            throw new IllegalArgumentException("Set a stock length of 1–1,000,000 mm and a smaller, nonnegative kerf.");
        }
        if (demands == null || demands.isEmpty() || demands.size() > MAX_DEMAND_ROWS) {
            throw new IllegalArgumentException("Enter 1–200 demand rows.");
        }

        List<Piece> pieces = new ArrayList<>();
        Map<Piece, Integer> expectedQuantities = new HashMap<>();
        for (Demand demand : demands) {
            validateDemand(demand, stockLengthMm - kerfMm, MAX_PIECES - pieces.size());
            Piece piece = new Piece(demand.orderReference().strip(), demand.lengthMm());
            expectedQuantities.merge(piece, demand.quantity(), Integer::sum);
            for (int quantity = 0; quantity < demand.quantity(); quantity++) {
                pieces.add(piece);
            }
        }
        pieces.sort(Comparator.comparingInt(Piece::lengthMm).reversed()
                .thenComparing(Piece::orderReference));

        List<OpenBar> openBars = new ArrayList<>();
        for (Piece piece : pieces) {
            int needed = piece.lengthMm() + kerfMm;
            var fitting = openBars.stream().filter(candidate -> candidate.remaining >= needed);
            OpenBar bar = (bestFit ? fitting.min(Comparator.comparingInt(candidate -> candidate.remaining))
                    : fitting.findFirst()).orElse(null);
            if (bar == null) {
                bar = new OpenBar(stockLengthMm);
                openBars.add(bar);
            }
            bar.pieces.add(piece);
            bar.remaining -= needed;
        }

        List<Bar> bars = openBars.stream()
                .map(bar -> new Bar(List.copyOf(bar.pieces), stockLengthMm - bar.remaining, bar.remaining))
                .toList();
        validatePlan(bars, stockLengthMm, kerfMm, expectedQuantities);
        long materialLength = pieces.stream().mapToLong(Piece::lengthMm).sum();
        long unusedLength = bars.stream().mapToLong(Bar::remainingLengthMm).sum();
        long totalStockLength = (long) stockLengthMm * bars.size();
        BigDecimal utilization = BigDecimal.valueOf(materialLength * 100)
                .divide(BigDecimal.valueOf(totalStockLength), 2, RoundingMode.HALF_UP);
        return new Plan(stockLengthMm, kerfMm, bars, pieces.size(), bars.size(),
                (long) kerfMm * pieces.size(), unusedLength, utilization);
    }

    private static void validateDemand(Demand demand, int maxPieceLength, int remainingQuantity) {
        if (demand == null || demand.orderReference() == null || demand.orderReference().isBlank()
                || demand.orderReference().strip().length() > 40) {
            throw new IllegalArgumentException("Each piece needs an order reference of 1–40 characters.");
        }
        if (demand.lengthMm() < 1 || demand.lengthMm() > maxPieceLength) {
            throw new IllegalArgumentException("Each piece and its cutting kerf must fit in one stock bar.");
        }
        if (demand.quantity() < 1 || demand.quantity() > remainingQuantity) {
            throw new IllegalArgumentException("Use positive quantities and at most 2,000 pieces in total.");
        }
    }

    private static void validatePlan(List<Bar> bars, int stockLengthMm, int kerfMm,
                                     Map<Piece, Integer> expectedQuantities) {
        Map<Piece, Integer> plannedQuantities = new HashMap<>();
        for (Bar bar : bars) {
            int plannedLength = 0;
            for (Piece piece : bar.pieces()) {
                plannedQuantities.merge(piece, 1, Integer::sum);
                plannedLength += piece.lengthMm() + kerfMm;
            }
            if (plannedLength != bar.usedLengthMm() || bar.remainingLengthMm() < 0
                    || plannedLength + bar.remainingLengthMm() != stockLengthMm) {
                throw new IllegalStateException("Generated bar does not reconcile with stock length.");
            }
        }
        if (!expectedQuantities.equals(plannedQuantities)) {
            throw new IllegalStateException("Generated plan does not fulfill the requested quantities.");
        }
    }

    private static final class OpenBar {
        private final List<Piece> pieces = new ArrayList<>();
        private int remaining;

        private OpenBar(int lengthMm) {
            remaining = lengthMm;
        }
    }
}
