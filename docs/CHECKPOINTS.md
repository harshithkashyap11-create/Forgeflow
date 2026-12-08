# ForgeFlow delivery checkpoints

Starting point: `c6a69cf1aa133ca4bf2681abb42709fed441f0f5` on `main`. Delivery branch: `codex/forgeflow-complete-improvements`. Historical results are recorded in the [Oracle guide](ORACLE_VERIFICATION.md), [acceptance checklist](COMPLETION_CHECKLIST.md) and [benchmark report](BENCHMARK_REPORT.md).

| Package | Starting point and owning path | Delivery criterion | State |
| --- | --- | --- | --- |
| 1 · Product route | Catalogue checks the graph; planner adds implicit shared cutting prerequisites. `ProductCatalogue`, `OrderSelection`, `RoutedProduction` | Enforce the cut-first contract and preserve historical routes and existing execution | Verified on H2, Oracle and Chromium |
| 2 · Authorization | Account sessions, departmental checks and existing specialist APIs. `FactoryAccess`, `AccountAdministration` and factory controllers | Exercise critical allowed and denied operations, side effects, scope and session revocation | Verified targeted matrix on H2 |
| 3 · Faculty evidence | Script and guide use ambiguous procurement wording. `frontend/verification/faculty-workflow.js` | Show stock shortfall, inspected receipt and the updated stock result; reconcile historical claims | Verified in packaged Chromium replay |
| 4 · Cut exceptions | Exact planned measurements required. `RoutedProduction`, `RoutedMaterial.jsx` | Record rejected output, reconcile stock and route exactly the outstanding replacement | Verified on H2, Oracle and Chromium |
| 5 · Order changes | Quote cancellation and shipment release exist. `OrdersService`, routed commitments and billing | Atomically cancel reviewed unstarted work and explicitly close settled orders | Verified on H2, Oracle and Chromium |
| 6 · Quality states | Quantity ledgers discriminate rework, aggregate status can say rejected. `Fulfilment`, `FulfilmentPanel.jsx` | Distinguish each actionable stage including final rejection through reinspection and partial shipment | Verified on H2, Oracle and Chromium |
| 7 · Operational timing | Execution clocks and active exclusions exist. `ProductionService`, `FactoryTime` | Enforce early start policy, expose actual times and test overruns and repair | Verified on H2, Oracle and Chromium |
| 8 · Selection explanation | Review captures aggregate models and placement. `OrderSelection`, `OrderSelection.jsx` | Expose inputs, postponement reasons, current version and outcome limits | Verified on H2, Oracle and Chromium |
| 9 · Order costs | Quotes capture estimates and ledger records actual entries. `OrdersService`, `ExecutiveReport` | Compare compatible bases, preserve rounding and explain report periods | Verified on H2, Oracle and Chromium |
| 10 · Sandbox replay | Saves assumptions and results. `FactorySandbox`, `Sandbox.jsx` | Replay a complete immutable versioned snapshot after live data changes | Verified on H2, Oracle and Chromium |
| 11 · Alternatives and evidence | Bounded algorithm fixtures and Sandbox comparisons. `OrderSelection`, `FactorySandbox`, `AcademicBenchmarkTest` | Find feasible alternatives to a failed aggregate winner and independently check outcomes | Verified bounded alternative and algorithm fixtures |
| 12 · Recovery and workload | Oracle Free Lite verified a logical restore. `database/verification`, `OPERATIONS.md` | Repeat isolated reconciliation and measure representative reads, reports and lock contention | Verified logical restore and synthetic workload on Oracle Free Lite. Full-distribution pilot gate open. |

## Milestone 1 verification

Executed on 8 December 2026 with JDK 21 and Node 22. The default backend suite discovered 130 tests, passed 116 and skipped 14 Oracle-only cases. The isolated Oracle Free Lite run passed all 14 opt-in cases after a fresh v27 install. Reconciliation passed again after the Java suite. The frontend production build and the packaged Chromium faculty replay passed. The replay showed that Order #1 needed one 6,000 mm bar, recorded two inspected units including a spare and then showed stock sufficiency. The replay also verified shared cutting, repair, predecessor protection and partial billing. Historical upgrade and logical recovery results remain in the Oracle guide.

## Quality and rework verification

The three new quality-state cases passed on H2 and on a fresh disposable Oracle Free Lite owner. They cover partial inspection and shipment protection, repeated rework, full acceptance, final rejection and original inspection rows with legacy nullable fields. The packaged Chromium replay exercised pending rework, ready for reinspection, acceptance and partial delivery. Quality state is derived from inspection and rework balances, including for orders recorded under the previous aggregate policy.

## Selection and algorithm verification

Sixteen focused H2 cases passed. These include the existing algorithm reference fixtures and the integrated case where the aggregate winner has no compatible material and the rule selects a verified alternative. The two new planning API cases also passed on Oracle Free Lite. They exercised stale reviews, masking operational placement for Sales, proof of a deadline failure, and an unresolved shift window. The frontend build and packaged Chromium faculty workflow passed.

## Sandbox replay verification

Ten product and planning cases passed on H2 and the same ten passed on a fresh v28 Oracle Free Lite schema. The replay case changed compatible stock value, labour and machine rates, a production assignment and machine availability after saving. It then compared the complete recomputed report with the saved report and checked operational table counts and the planning version. The v27-to-v28 fixture preserved the original scenario row and left it without a replay snapshot. Chromium reopened a newly saved scenario and displayed a matching replay.

## Order-cost verification

Thirteen focused H2 cases, the Oracle cost comparison witness, the frontend build and the packaged Chromium flow passed. The two-period fixture verifies cumulative rounding, late expense recognition, a reversal and current-record restatement. The browser verified the measured material charge after remnant credit, the captured conversion charges and the allocation to a partially delivered order.

## Operational timing verification

Nine focused H2 clock and repair cases and four Oracle clock cases passed. The overrun test kept the first assignment active after its planned end and exercised a repair for the following assignment, with both resources switched to a different available pair. The Spring clock tests include daylight-saving gaps and folds. The v28 Oracle upgrade and v29 fresh installation reconciled. The packaged Chromium replay rejected an early start, advanced the disposable demo clock, and completed the ordinary production and billing workflow.

## Measured-cut replacement verification

Eleven focused H2 cases passed. The separate-transaction replacement witness also passed on v30 Oracle after upgrading a populated v29 schema. It checked an injected rollback, two simultaneous confirmations returning one plan, an identical measurement retry, dependency protection before replacement, exact one-piece demand and ₹295.90 net material charge and ₹74.10 retained in remnants from ₹370.00 of original stock value. Post-suite Oracle reconciliation passed. The packaged Chromium replacement variant measured an 850 mm rejected side, reserved one compatible replacement and continued through inspection, delivery, billing and replay.

## Cancellation and closure verification

The three lifecycle cases passed on H2 and on a fresh v31 Oracle Free Lite schema. They checked unauthorized and stale requests, injected rollback, exact reservation releases, protection of shared and started commitments, and retention of paid invoices and deliveries after closure. The packaged Chromium lifecycle variant delivered and settled the complete order, closed it, and cancelled a separate unstarted enquiry.

## Milestone commits

| Packages | Git commit |
| --- | --- |
| 1–3 · Route, permissions and faculty workflow | `0f10301` |
| 6 · Quality and rework | `6d56f73` |
| 8 and 11 · Planning explanation and bounded alternatives | `63fd193` |
| 10 · Replayable Sandbox | `8cfd297` |
| 9 · Cost comparison | `a657cd3` |
| 7 · Operational timing | `3646f33` |
| 4 · Measured-cut replacement | `a21e15a` |
| 5 · Order cancellation and closure | `2e73214` |

## Recovery and workload evidence

The v31 fixture was exported and restored into a separate disposable Oracle Free Lite database. The independent aggregate comparison and reconciliation passed on 75 tables and 573 rows. The restored app exposed 16 workspace orders, including one cancelled and one closed order, and both captured scenarios replayed with matching results. The synthetic workload uses authenticated workspace and executive reads, plus independent JDBC transactions contending for the planning lock. Full-distribution backup and restore, live factory workloads and institutional syllabus confirmation remain external verification items. [Operations](OPERATIONS.md) · [Measurements](BENCHMARK_REPORT.md)

## Final integration checks

- Maven package completed with 160 discovered tests, 129 passed and 31 opt-in cases skipped in the default run. The separate v31 Oracle runs passed 26 operational tests, four clock cases and two workload cases.
- Fresh v31, both historical data-preservation fixtures and all twenty-five v6–v30 upgrade entry points reconciled in isolated schemas. The migration matrix verified planning version 42 after every independent upgrade.
- The Node 22 production build passed. The combined packaged Chromium replay verified shortage and receipt, early-start and predecessor conflicts, measured rejection and replacement, quality and dispatch, full payment, order closure, cancellation and Sandbox replay. The browser receipt reload check also passed.
