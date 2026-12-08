package com.forgeflow.algorithms;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finite inventory variant. Each input unit is exclusive and can be opened at most once. */
public final class StockCutting {
    private static final int MAX_EXACT_PIECES = 28;
    private static final int MAX_EXACT_STOCK = 80;
    private static final int MAX_EXACT_NODES = 300_000;

    private static final int MAX_DEMAND_TYPES = 200;
    private static final int MAX_PIECES = 2000;

    public record Limits(int demandTypes, int pieces, int exactPieces, int exactStock, int exactNodes) {}
    public static Limits limits() {
        return new Limits(MAX_DEMAND_TYPES, MAX_PIECES, MAX_EXACT_PIECES, MAX_EXACT_STOCK, MAX_EXACT_NODES);
    }

    public enum SearchStatus { GREEDY_FEASIBLE, EXACT_FALLBACK_FEASIBLE, PROVEN_INFEASIBLE, NO_HEURISTIC_FIT, SEARCH_LIMIT }
    public static final class SearchFailure extends IllegalArgumentException {
        private final SearchStatus status;
        SearchFailure(SearchStatus status, String message) {
            super(message);
            this.status = status;
        }
        public SearchStatus status() { return status; }
    }

    public enum Strategy { FIRST_FIT, BEST_FIT }
    public record Unit(long id, int length, boolean remnant) {}
    public record Demand(long order, int length, int quantity) {}
    public record Bar(long stockId, int stockLength, int remaining, Map<Long, Integer> cuts) {}
    public record Plan(List<Bar> bars, int pieces, long inputMm, long finishedMm, long kerfMm, long remainingMm, SearchStatus searchStatus) {}
    private record Piece(long order, int length) {}

    public Plan plan(List<Unit> stock, List<Demand> demand, int kerf, Strategy strategy) {
        if (demand.isEmpty() || demand.size() > MAX_DEMAND_TYPES || kerf < 0 || kerf >= 1_000_000 || strategy == null) {
            throw new IllegalArgumentException("Choose 1–200 orders, a cutting strategy and a valid kerf.");
        }
        Map<Long, Demand> expected = new LinkedHashMap<>();
        var pieces = new ArrayList<Piece>();
        for (Demand row : demand) {
            if (row.length < 1 || row.length > 1_000_000 || row.quantity < 1
                    || row.quantity > MAX_PIECES - pieces.size() || expected.putIfAbsent(row.order, row) != null) {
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
        Map<Long, Unit> units = new LinkedHashMap<>();
        for (Unit unit : unopened) units.put(unit.id(), unit);
        long requiredLength = pieces.stream().mapToLong(piece -> piece.length() + kerf).sum();
        long availableLength = units.values().stream().mapToLong(Unit::length).sum();
        int longestBar = units.values().stream().mapToInt(Unit::length).max().orElse(0);
        if (availableLength < requiredLength || longestBar < pieces.getFirst().length() + kerf)
            throw new SearchFailure(SearchStatus.PROVEN_INFEASIBLE,
                "Available compatible stock cannot fit the required length or largest piece including kerf.");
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
                    return exactFallback(units, pieces, expected, kerf, strategy);
                }
                unopened.remove(unit);
                bar = new OpenBar(unit);
                opened.add(bar);
            }
            bar.remaining -= needed;
            bar.cuts.merge(piece.order, 1, Integer::sum);
        }
        return validate(bars(opened), units, expected, pieces.size(), kerf, SearchStatus.GREEDY_FEASIBLE);
    }

    private Plan exactFallback(Map<Long, Unit> units, List<Piece> pieces, Map<Long, Demand> expected, int kerf, Strategy strategy) {
        if (pieces.size() > MAX_EXACT_PIECES || units.size() > MAX_EXACT_STOCK)
            throw new SearchFailure(SearchStatus.NO_HEURISTIC_FIT,
                strategy + " found no feasible placement. The case is above the finite-stock exact-search size limit.");
        var bars = units.values().stream().map(OpenBar::new).toList();
        var search = new ExactSearch(pieces, bars, kerf);
        if (search.place(0))
            return validate(bars(bars), units, expected, pieces.size(), kerf, SearchStatus.EXACT_FALLBACK_FEASIBLE);
        if (search.limited)
            throw new SearchFailure(SearchStatus.SEARCH_LIMIT,
                "Finite-stock search stopped at its node budget or was interrupted. Feasibility is unknown.");
        throw new SearchFailure(SearchStatus.PROVEN_INFEASIBLE,
            "An exhaustive search proved that the available compatible stock cannot fit the requested pieces with kerf.");
    }

    private List<Bar> bars(List<OpenBar> opened) {
        return opened.stream().filter(b -> !b.cuts.isEmpty())
            .map(b -> new Bar(b.unit.id, b.unit.length, b.remaining, Map.copyOf(b.cuts))).toList();
    }

    private Plan validate(List<Bar> bars, Map<Long, Unit> units, Map<Long, Demand> expected,
                          int pieces, int kerf, SearchStatus status) {
        var usedUnits = new java.util.HashSet<Long>();
        Map<Long, Integer> allocated = new LinkedHashMap<>();
        long input = 0;
        long finished = 0;
        long remaining = 0;
        for (Bar bar : bars) {
            var unit = units.get(bar.stockId());
            if (unit == null || !usedUnits.add(unit.id()) || unit.length() != bar.stockLength())
                throw new IllegalStateException("A plan must use distinct compatible stock units of known lengths.");
            long used = 0;
            for (var cut : bar.cuts.entrySet()) {
                Demand row = expected.get(cut.getKey());
                if (row == null || cut.getValue() < 1)
                    throw new IllegalStateException("A plan must contain positive quantities of requested pieces.");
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
        return new Plan(bars, pieces, input, finished, (long) kerf * pieces, remaining, status);
    }

    /** Equal remaining capacities are interchangeable when the only objective is feasibility. */
    private static final class ExactSearch {
        private final List<Piece> pieces;
        private final List<OpenBar> stock;
        private final int kerf;
        private int nodes;
        private boolean limited;

        ExactSearch(List<Piece> pieces, List<OpenBar> stock, int kerf) {
            this.pieces = pieces;
            this.stock = stock;
            this.kerf = kerf;
        }

        boolean place(int level) {
            if (level == pieces.size()) return true;
            if (++nodes > MAX_EXACT_NODES || Thread.currentThread().isInterrupted()) {
                limited = true;
                return false;
            }
            var piece = pieces.get(level);
            int length = piece.length + kerf;
            var tried = new java.util.HashSet<Integer>();
            for (var bar : stock) {
                if (bar.remaining < length || !tried.add(bar.remaining)) continue;
                bar.remaining -= length;
                bar.cuts.merge(piece.order, 1, Integer::sum);
                if (place(level + 1)) return true;
                bar.remaining += length;
                bar.cuts.compute(piece.order, (key, count) -> count == 1 ? null : count - 1);
                if (limited) return false;
            }
            return false;
        }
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
