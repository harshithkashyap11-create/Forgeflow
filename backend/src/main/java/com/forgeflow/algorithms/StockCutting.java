package com.forgeflow.algorithms;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finite inventory variant. Each input unit is exclusive and can be opened at most once. */
public final class StockCutting {
    public enum Strategy { FIRST_FIT, BEST_FIT }
    public record Unit(long id, int length, boolean remnant) {}
    public record Demand(long order, int length, int quantity) {}
    public record Bar(long stockId, int stockLength, int remaining, Map<Long, Integer> cuts) {}
    public record Plan(List<Bar> bars, int pieces, long inputMm, long finishedMm, long kerfMm, long remainingMm) {}
    private record Piece(long order, int length) {}

    public Plan plan(List<Unit> stock, List<Demand> demand, int kerf, Strategy strategy) {
        if (demand.isEmpty() || demand.size() > 200 || kerf < 0 || kerf >= 1_000_000 || strategy == null) {
            throw new IllegalArgumentException("Choose 1–200 orders, a cutting strategy and a valid kerf.");
        }
        Map<Long, Demand> expected = new LinkedHashMap<>();
        var pieces = new ArrayList<Piece>();
        for (Demand row : demand) {
            if (row.length < 1 || row.length > 1_000_000 || row.quantity < 1
                    || row.quantity > 2_000 - pieces.size() || expected.putIfAbsent(row.order, row) != null) {
                throw new IllegalArgumentException("Select distinct orders with at most 2,000 valid pieces in total.");
            }
            for (int i = 0; i < row.quantity; i++) pieces.add(new Piece(row.order, row.length));
        }
        pieces.sort(Comparator.comparingInt(Piece::length).reversed().thenComparingLong(Piece::order));
        var unopened = new java.util.TreeSet<>(Comparator.comparing(Unit::remnant).reversed()
            .thenComparingInt(Unit::length).thenComparingLong(Unit::id));
        var stockIds = new java.util.HashSet<Long>();
        for (Unit unit : stock) {
            if (unit.length < 1 || unit.length > 1_000_000 || !stockIds.add(unit.id)) {
                throw new IllegalArgumentException("Stock units must have unique identifiers and valid lengths.");
            }
            unopened.add(unit);
        }
        var opened = new ArrayList<OpenBar>();
        for (Piece piece : pieces) {
            int needed = piece.length + kerf;
            var fitting = opened.stream().filter(bar -> bar.remaining >= needed);
            var bar = (strategy == Strategy.BEST_FIT
                ? fitting.min(Comparator.comparingInt(candidate -> candidate.remaining))
                : fitting.findFirst()).orElse(null);
            if (bar == null) {
                Unit unit = unopened.ceiling(new Unit(Long.MIN_VALUE, needed, true));
                if (unit == null || unit.length < needed) {
                    unit = unopened.ceiling(new Unit(Long.MIN_VALUE, needed, false));
                }
                if (unit == null) {
                    throw new IllegalArgumentException("Available compatible stock cannot fit order " + piece.order
                        + " (" + piece.length + " mm plus kerf) using " + strategy + ".");
                }
                unopened.remove(unit);
                bar = new OpenBar(unit);
                opened.add(bar);
            }
            bar.remaining -= needed;
            bar.cuts.merge(piece.order, 1, Integer::sum);
        }
        var bars = opened.stream().map(b -> new Bar(b.unit.id, b.unit.length, b.remaining, Map.copyOf(b.cuts))).toList();
        return validate(bars, expected, pieces.size(), kerf);
    }

    private Plan validate(List<Bar> bars, Map<Long, Demand> expected, int pieces, int kerf) {
        Map<Long, Integer> allocated = new LinkedHashMap<>();
        long input = 0;
        long finished = 0;
        long remaining = 0;
        for (Bar bar : bars) {
            long used = 0;
            for (var cut : bar.cuts.entrySet()) {
                Demand row = expected.get(cut.getKey());
                allocated.merge(row.order, cut.getValue(), Integer::sum);
                used += (long) (row.length + kerf) * cut.getValue();
                finished += (long) row.length * cut.getValue();
            }
            if (bar.remaining < 0 || used + bar.remaining != bar.stockLength) {
                throw new IllegalStateException("Stock length, pieces and kerf do not reconcile.");
            }
            input += bar.stockLength;
            remaining += bar.remaining;
        }
        for (var entry : expected.entrySet()) {
            if (allocated.getOrDefault(entry.getKey(), 0) != entry.getValue().quantity) {
                throw new IllegalStateException("Demand and planned piece quantities do not reconcile.");
            }
        }
        return new Plan(bars, pieces, input, finished, (long) kerf * pieces, remaining);
    }

    private static final class OpenBar {
        final Unit unit;
        final Map<Long, Integer> cuts = new LinkedHashMap<>();
        int remaining;

        OpenBar(Unit unit) {
            this.unit = unit;
            remaining = unit.length;
        }
    }
}
