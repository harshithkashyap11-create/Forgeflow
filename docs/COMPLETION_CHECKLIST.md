# Faculty acceptance checklist

This checklist maps faculty specification sections 3–61 and examiner Sections D, O, V and Y to the implemented paths and remaining work. A verified path has an executed check. Broader requirements with unimplemented or unverified details remain partial.

| ID | Status | Implemented path and remaining detail |
| --- | --- | --- |
| M01 | Partial | Profile, readiness, hold, effective revisions, factory rates, remnant and approval thresholds, shifts, holidays and breaks. Resource-specific rates and operating calendar policy remain open. |
| M02 | Partial | BCrypt, expiring revocable browser sessions, audited responsibilities, department and resource checks, Finance and Quality workspaces. A configurable permission catalogue and full role matrix verification remain open. |
| M03 | Partial | Multiple employee and machine capabilities, leave, workload and work history with commitment checks. Richer shift coverage profiles remain open. |
| M04 | Verified path | Versioned immutable BOM, components and acyclic route, revision-bound product order and dependent routed jobs. Product lifecycle tests run on H2 and Oracle. |
| M05 | Partial | Calculated quote revisions, approval, customer acceptance, selected confirmation and routed progression. Controlled post-publication cancellation and explicit order closure remain open. |
| M06 | Verified path | Durable review, DP against independent exhaustive reference, sequential comparison, finite stock, existing commitments, deadlines and resource feasibility. Assessment uses a seven-day window. |
| M07 | Verified path | Suppliers, specs, linked requirements, approved purchases, inspected partial receipts and whole original stock returns. Historical buying metrics are limited. |
| M08 | Verified path | Individual stock, source lineage, availability filters, stock control, movement history and retry-safe receipts. Browser reload and independent Oracle races passed. |
| M09 | Verified path | Finite compatible cross-order cutting, kerf, exact small feasibility fallback and independent solution validation. The two-bar witness passes. |
| M10 | Partial | Configured captured threshold, measured length conservation, scrap and loss, residual value and remnant origin. Replacing measured nonconforming pieces is open. |
| M11 | Verified path | Routed dependencies, capacity and readiness, deadline checks and durable assigned-slot previews. The UI shows a time-labelled list of slots. |
| M12 | Partial | Planning lock, overlap rejection, next same-pair slot, repair with qualified resources, protected work and audit. A manual alternate-pair picker remains open. |
| M13 | Verified path | Workers' own jobs, instant clocks, measured output, cumulative progress with operation identity, issues and review. DST, rollback and replay are independently exercised. |
| M14 | Verified path | Employee, machine, material and duration disruptions, downstream repair, protected work, durable comparisons and atomic publication. |
| M15 | Verified path | Quality criteria and retained accepted, rejected and rework dispositions, reasons and reinspection. |
| M16 | Verified path | Accepted-only shipment reservations, partial shipment, cancellation and separate delivery. Independent Oracle concurrency checks keep accepted stock conserved. |
| M17 | Verified path | Partial invoices and items, payment and allocation reversals, actual historical labour and machine rates, material costs, receivables and period profit. See [costing policy](PROFITABILITY_MODEL.md). |
| M18 | Partial | Quote and purchase approval rules, versioned decisions and persistent deduplicated role-routed notifications with unread state. A generalized configurable approval and event-routing system remains open. |
| M19 | Partial | Executive period metrics with order-level breakdown, receivables and risks. Cross-period cost recognition uses the current available costs; utilisation uses booked duration for completed jobs as denominator. |
| M20 | Partial | Durable Sandbox assumptions and results, hypothetical orders, costs, shifts, equipment and remnant policies, and verified live-data isolation. Historical scenarios cannot be recomputed independently from saved live inputs. |
| Integrated planning | Partial | Bounded alternative order sets reuse the live feasibility, packing, scheduling and cost assumptions. Sandbox ranks verified candidates using their packed stock cost and captured conversion and other cost assumptions. More alternative resource and sequence combinations remain open. |

## Examiner findings

| Finding | Status | Evidence or remaining work |
| --- | --- | --- |
| FF-AUDIT-001 | Verified | H2, Oracle and Chromium receipt retries, changed payload, concurrent replay and dropped response across reload. |
| FF-AUDIT-002 | Verified | H2 rollback and 600 elapsed seconds through both DST transitions. Oracle v9 conversion preserves active instant and previous duration. |
| FF-AUDIT-003 | Verified path | Routed quotation, procurement, measured production, rework, delivery and invoice are connected. See [demo](DEMO.md). |
| FF-AUDIT-004 | Verified | Both finite greedy modes recover the two-bar witness. Output separates proof, unsupported size and search limits. |
| FF-AUDIT-005 | Partial | Oracle fresh v27, every upgrade entry point, historical fixtures, 12 opt-in tests and logical fixture recovery passed. Full Data Pump backup and restore on a different Oracle distribution remain open. |
| FF-AUDIT-006 | Verified path | Measurement, quantity/value reconciliation and conversion cost covered by lifecycle and SQL assertions. |
| FF-AUDIT-007 | Verified | Accepted-only concurrent partial shipments, rework, cancellation and delivery. |
| FF-AUDIT-008 | Verified path | Invoice and payment balances, rounding and period definitions. Production, delivery and payment states remain independent. |
| FF-AUDIT-009 | Partial | Revocation, session limits and specialist boundaries have direct API tests. Wider faculty-specific role combinations need coverage. |
| FF-AUDIT-010 | Partial | Stock query index measured, cutting history reads batched, algorithms and contention measured. Larger production-shaped workspace workloads and end-to-end read latency remain open. |
| FF-AUDIT-011 | Verified path | JDK and Node setup, Oracle migration, demo seed, versioning, health and recovery commands documented and exercised. |
| FF-AUDIT-012 | Partial | Deadlines, dependency impact, Sandbox and aggregate KPIs connected. Independent historical replay remains open. |
| FF-AUDIT-013 | Partial | Persisted events and approval routing cover current implemented workflows. General rules and broader notification coverage remain open. |
| FF-AUDIT-014 | Verified | Algorithm scope, proven optimum, actual pruning, capped searches and reproducible comparisons documented. |
| FF-AUDIT-015 | Partial | Fictional browser roles and the packaged demo entry point exercised. Comprehensive responsive, keyboard and assistive-technology coverage remains open. |
| FF-AUDIT-016 | Partial | ER, operations, API, cost, benchmark, test and syllabus guides tracked. Real operating data and independent production recovery remain open. |

## Historical baseline checks at c6a69cf

| Check | Observed result |
| --- | --- |
| Backend default profile | 123 tests discovered, 111 passed, 12 Oracle-only tests skipped, zero failures |
| Oracle opt-in profile | 12 passed, including assignment, publication, receipt, fulfilment and finance under separate transactions |
| Frontend | Production build passed with Node 22 |
| Chromium | Routed workflow passed. Two orders share one bar, a logged machine outage is repaired, the downstream dependency is enforced, and the partial invoice leaves ₹1,750 outstanding |
| Oracle DDL and recovery | Fresh v27, all supported upgrade entry points, separate logical restore of 72 tables and 312 rows, and SQL reconciliation |
| Academic evidence | Both ER diagrams parse, and algorithm, concurrency and indexed Oracle query fixtures were executed |

See the [checkpoint record](CHECKPOINTS.md) for results executed during subsequent milestones.

## Cross-cutting evidence

- [x] Verify Oracle fresh schema, every supported upgrade entry point, representative data-preservation fixtures, production-clock fixture and logical restore into a separate app schema. Full Data Pump recovery remains open.
- [x] Verify default backend suite, frontend build, Oracle independent-transaction checks, stale proposals, failed transitions, receipt replay, partial dispatch, finance and Sandbox isolation.
- [x] Measure the synthetic algorithm, stock-query and contention fixtures. See [benchmarks](BENCHMARK_REPORT.md).
- [x] Publish deployment and setup, environment separation, health and recovery, ER and relational design, API and permissions, concurrency and financial policy, and algorithm and syllabus guidance.
- [ ] Complete the full permission, responsive and keyboard/assistive-technology acceptance matrix. The Sandbox navigation and visible keyboard focus passed at a 390 px viewport.
- [ ] Validate deployment with full Oracle distribution backup/restore and representative factory workloads.
