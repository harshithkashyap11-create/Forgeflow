package com.forgeflow.algorithms;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Bounded exhaustive bin packing for identical, unlimited stock bars. */
public final class ExactCutting {
    public static final int MAX_PIECES = 20;
    public static final long MAX_NODES = 1_000_000;
    public record Result(CuttingStrategy.Plan plan, boolean optimal, long nodes, int lowerBound, String status) {}

    public Result solve(int stockLength, int kerf, List<CuttingStrategy.Demand> demand, long nodeLimit) {
        if (nodeLimit < 1 || nodeLimit > MAX_NODES) throw new IllegalArgumentException("Node limit must be between 1 and 1,000,000.");
        // The existing baseline validates dimensions, quantities and references before search.
        var baseline = new GreedyCutting().plan(stockLength, kerf, demand);
        if (baseline.pieceCount() > MAX_PIECES) throw new IllegalArgumentException("Exact search supports at most 20 pieces.");
        var pieces = new ArrayList<CuttingStrategy.Piece>();
        for (var bar : baseline.bars()) pieces.addAll(bar.pieces());
        pieces.sort(Comparator.comparingInt(CuttingStrategy.Piece::lengthMm).reversed()
            .thenComparing(CuttingStrategy.Piece::orderReference));
        long occupied = pieces.stream().mapToLong(p -> (long) p.lengthMm() + kerf).sum();
        int bound = (int) ((occupied + stockLength - 1) / stockLength);
        Search search = new Search(stockLength, kerf, pieces, baseline, nodeLimit);
        search.visit(0);
        validate(search.best, baseline, stockLength, kerf);
        return new Result(search.best, !search.interrupted, search.nodes, bound,
            search.interrupted ? "INCOMPLETE_SEARCH" : "OPTIMAL");
    }

    private static void validate(CuttingStrategy.Plan plan, CuttingStrategy.Plan baseline, int stock, int kerf) {
        Map<CuttingStrategy.Piece, Integer> actual = new HashMap<>(), expected = new HashMap<>();
        for (var bar : baseline.bars()) for (var p : bar.pieces()) expected.merge(p, 1, Integer::sum);
        for (var bar : plan.bars()) {
            int used = 0;
            for (var p : bar.pieces()) { actual.merge(p, 1, Integer::sum); used += p.lengthMm() + kerf; }
            if (used != bar.usedLengthMm() || used + bar.remainingLengthMm() != stock || bar.remainingLengthMm() < 0)
                throw new IllegalStateException("Exact plan does not reconcile stock and kerf.");
        }
        if (!actual.equals(expected)) throw new IllegalStateException("Exact plan does not reconcile demand.");
    }

    private static final class Search {
        final int stock, kerf;
        final List<CuttingStrategy.Piece> pieces;
        final long limit;
        final List<List<CuttingStrategy.Piece>> bars = new ArrayList<>();
        final List<Integer> remaining = new ArrayList<>();
        CuttingStrategy.Plan best;
        long nodes;
        boolean interrupted;
        Search(int stock, int kerf, List<CuttingStrategy.Piece> pieces, CuttingStrategy.Plan baseline, long limit) {
            this.stock = stock; this.kerf = kerf; this.pieces = pieces; this.best = baseline; this.limit = limit;
        }
        void visit(int index) {
            if (interrupted) return;
            if (nodes >= limit || Thread.currentThread().isInterrupted()) { interrupted = true; return; }
            nodes++;
            if (index == pieces.size()) { if (bars.size() < best.barsUsed()) save(); return; }
            if (bars.size() >= best.barsUsed()) return;
            var piece = pieces.get(index);
            int need = piece.lengthMm() + kerf;
            var seen = new HashSet<Integer>();
            for (int i = 0; i < bars.size(); i++) {
                int free = remaining.get(i);
                if (free >= need && seen.add(free)) {
                    remaining.set(i, free - need); bars.get(i).add(piece);
                    visit(index + 1);
                    bars.get(i).remove(bars.get(i).size() - 1); remaining.set(i, free);
                }
            }
            bars.add(new ArrayList<>(List.of(piece))); remaining.add(stock - need);
            visit(index + 1);
            bars.remove(bars.size() - 1); remaining.remove(remaining.size() - 1);
        }
        void save() {
            var result = new ArrayList<CuttingStrategy.Bar>();
            long unused = 0, finished = 0;
            for (int i = 0; i < bars.size(); i++) {
                int free = remaining.get(i); unused += free;
                for (var p : bars.get(i)) finished += p.lengthMm();
                result.add(new CuttingStrategy.Bar(List.copyOf(bars.get(i)), stock - free, free));
            }
            var utilization = BigDecimal.valueOf(finished * 100).divide(BigDecimal.valueOf((long) stock * bars.size()), 2, RoundingMode.HALF_UP);
            best = new CuttingStrategy.Plan(stock, kerf, List.copyOf(result), pieces.size(), bars.size(),
                (long) kerf * pieces.size(), unused, utilization);
        }
    }
}
