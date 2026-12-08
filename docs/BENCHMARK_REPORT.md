# Benchmark report

The deterministic fixtures represent fictional factory activity. Run with JDK 21 from the repository root. Each Java optimisation benchmark reports the median of 21 timed calls after warm-up using `System.nanoTime`. Use the printed measurements when replaying on a different machine or JVM. Each comparison records feasibility or verifies the expected objective before reporting.

```sh
(cd backend && ./mvnw -B -Dtest=AcademicBenchmarkTest,ExactCuttingBenchmarkTest,OrderKnapsackTest,AssignmentContentionBenchmarkTest test)
```

| Fixture and comparison | Measured objective or feasibility | Median time, baseline → changed |
| --- | --- | ---: |
| 100 seeded orders, 480-minute capacity. Sequential priority versus 0/1 DP | 50,241 → 119,257 contribution cents. DP uses 480 minutes. Optimal within the aggregate model | 45.020 → 326.937 µs |
| Six pieces across two orders. Separate versus combined compatible cutting | 5 → 3 stock bars. Both results validate | 95.842 → 69.029 µs |
| New stock only versus eligible remnants | 18,000 → 15,003 mm issued. Both results validate | 83.563 → 83.782 µs |
| Four jobs. Serial fixed-pair baseline versus resource-aware scheduling | 2 → 4 scheduled operations | 0.327 → 316.785 µs |
| Two original slots. Full rebuild versus targeted repair | 2 → 1 changed slot. Both results are feasible | 271.541 → 128.698 µs |

The identical-stock exact fixture has ten fixed pieces, 600 mm bars and 3 mm kerf. First fit uses five bars, best fit uses four, and exact search proves four in 22 nodes. Five 12-piece fixtures seeded with 71821 prove 8, 7, 7, 7 and 9 bars. The independent exhaustive reference covers 80 further small cases. Exact minimisation is restricted to identical unlimited stock. The finite-stock fallback proves feasibility or infeasibility only on cases whose search completes. [Cutting design and fixture data](algorithms/CUTTING.md)

## Contention

The H2 benchmark submits competing assignments from independent transactions against one employee and machine. Each run commits one contender. Remaining contenders receive an expected conflict and there were no transient errors in the recorded run.

| Contenders | Median | Maximum |
| ---: | ---: | ---: |
| 2 | 15.065 ms | 15.065 ms |
| 5 | 20.202 ms | 33.567 ms |
| 10 | 38.890 ms | 60.044 ms |
| 100 | 200.927 ms | 336.192 ms |

Oracle has separate functional races for assignment and publication, stock receipt and reservation, repair, and shipment. These Oracle tests establish isolation and conservation for the exercised cases. The H2 timings and the fictional SQL fixture give separate performance measurements. [Oracle test commands](ORACLE_VERIFICATION.md)

## Oracle indexed lookup

In a disposable Oracle 23.26.4 schema run `@verification/benchmark-stock-query.sql` from `database/`. It creates a synthetic table with 20,000 stock rows. A 300-pass selective count matched 46 rows on each pass and took 110 ms using a forced full scan and 10 ms using the compound index. The recorded plans showed a table full scan and an index range scan respectively. The fixture isolates the predicate from the full application workspace and measures warm repeated calls. Use `@verification/analytical-queries.sql` separately for operational examples.

## Bounded alternatives in integrated order selection

`ProductCatalogueTest.fallsBackToAVerifiedOrderSetAndMarksTheReviewStale` creates two fictional 900 mm orders requiring eight minutes each. The aggregate budget is eight minutes and the saw kerf is 3 mm. The ₹9,000 quotation wins the aggregate model but has no stock of its specified material. Excluding it makes the ₹3,000 quotation eligible for the only 1,000 mm compatible bar. The independent length check is 900 mm piece + 3 mm kerf + 97 mm tail = 1,000 mm. With sufficient stock for both products, the original aggregate winner becomes feasible. The two integrated witnesses used deterministic data and no random seed and passed on H2 and Oracle Free Lite using JDK 21. No timing sample was collected for this pair.

The model proves the maximum contribution only for the single minutes budget. Operational assessment checks up to eight distinct sets: the aggregate winner, the sequential baseline if different, and at most six rebuilt sets obtained by excluding one order from the aggregate winner. A verified available-resource placement is a feasible witness. A material lower bound or completed exact feasibility search can disprove a given set. A budgeted packing or scheduling stop leaves feasibility unknown. No search over all factory schedules or all order subsets is claimed.
