# Faculty acceptance checklist

Status starts from the faculty specification sections 3–61, the external examiner's Sections D, O, V and Y, and repository HEAD at `d9e01df`. Check a row against evidence from the normal operator workflow and persistence before marking it verified. Overlapping FF identifiers in the specification are grouped by M01–M20 below.

| ID | Status | Existing behavior and open acceptance work |
| --- | --- | --- |
| M01 | Partial | Versioned factory profile, readiness checks, hold for new work, base currency, factory rate snapshots, remnant minimum, quote limit and scheduling defaults are connected. Resource-specific rates and full operating calendar policy remain. |
| M02 | Partial | Browser sessions expire and revoke. Multiple department-checked specialist grants, audit, Finance and Quality actions are connected. The full configurable permission catalogue remains open. |
| M03 | Partial | Multiple qualifications, dated leave, workload and latest work history are connected. Leave and qualification edits protect commitments. Multiple machine capabilities and shift coverage profiles remain open. |
| M04 | Partial | Published BOMs and acyclic manufacturing routes are immutable. Enquiries keep their revision and derive component demand. Routed work order generation is open. |
| M05 | Partial | Product enquiries, calculated versioned quotes, validity, customer acceptance and selection-based confirmation are connected. Post-confirmation routed manufacture and closure are open. |
| M06 | Partial | Stored manager reviews compare 0/1 knapsack against sequential selection, check compatible stock and resource availability, and confirm accepted product commitments. Exhaustive small-instance comparison passes. Bounded review covers a seven-day window and presently considers confirmed product commitments plus existing assignments. |
| M07 | Partial | Suppliers, specifications, finite-stock shortage estimates, approvals, purchase orders and inspected receipts are wired. Supplier returns and long-term purchasing analysis remain open. |
| M08 | Partial | Physical units, reservations, movements and returns exist. Receipt replay is verified in H2, Oracle and Chromium. Grade, profile, location, filtering, issue, quarantine, scrap and audited adjustments are connected. Planned versus measured stock issue and consumption remain open. |
| M09 | Partial | Cross-order kerf-aware finite greedy planning exists. Bounded finite fallback distinguishes feasible, proven infeasible, unavailable exact search and a search limit. Both greedy modes now recover the two-bar witness. Multi-component BOM integration and measured cutting remain open. |
| M10 | Partial | Remnants retain parent and residual value. Frozen thresholds classify planned tails as reusable or scrap and record related value. Measured yield and reconciliation remain. |
| M11 | Partial | Scoped cutting schedule preview and publication exist. Add routed dependent work, durations, readiness, deadlines, explanatory timeline and durable proposals. |
| M12 | Partial | Shared lock, time and resource conflicts, slot suggestions and override audit exist. Add resource alternatives, verify protected assignments and exercise independent Oracle races. |
| M13 | Partial | Worker instructions and start/pause/resume/complete exist. Clock conversion, migration rollback and elapsed time through the DST gap and fold pass H2 regression tests. Add retry-safe measured progress, issue routing and supervisor review. |
| M14 | Partial | Disruption and bounded repair for cutting exist. Add material and duration impacts and downstream propagation, with durable reviewed comparisons. |
| M15 | Partial | Whole-order inspection exists. Add configured criteria, accepted/rejected/rework quantities and history, defects and disposition. |
| M16 | Partial | Full accepted-order dispatch exists. Add partial quantities, reservations, cancellation, release and distinct delivery, backed by concurrent conservation checks. |
| M17 | Partial | Payments, expenses, reversals and estimated costing exist. Add invoices, allocations, receivables, historical actual labour and machine rates, revenue policy and period operating profit. |
| M18 | Partial | Decisions and audit exist. Add effective approval policies, versioned requests and persistent role-routed notifications with ownership, unread state and deduplication. |
| M19 | Partial | Executives can inspect orders and costs. Add filtered aggregate financial, quality, delivery, yield, remnant, utilisation and risk metrics with drill-downs. |
| M20 | Partial | Read-only stock and schedule scenarios exist. Add durable, versioned, isolated factory snapshots, inputs across commercial/material/capacity models and comparable cost and feasibility results. |
| Integrated planning | Missing | Generate bounded complete candidates across order selection, material, schedule, deadlines and cost. Verify feasibility independently and report best found and search limits. |

## Examiner findings

| Finding | Status | Closure evidence required |
| --- | --- | --- |
| FF-AUDIT-001 | Verified | Required receipt operation identity, concurrent matching replay and changed payload rejection. Chromium reload replay returned the original two stock units after a committed response was dropped. |
| FF-AUDIT-002 | Verified locally | H2 verifies rollback before and after assignment migration and exactly 600 elapsed seconds through both transitions. Oracle v9 upgrade preserves the verified active instant and accumulated duration. |
| FF-AUDIT-003 | Missing | One connected BOM-to-delivery and invoice workflow. |
| FF-AUDIT-004 | Verified locally | Both greedy modes recover the two-bar witness through bounded exhaustive fallback. Search failures report proof, unsupported size or a reached budget. |
| FF-AUDIT-005 | Partial | Oracle fresh install, v3/v5/v9 upgrades and seven transaction checks passed. Restore and other historical upgrade paths remain. |
| FF-AUDIT-006 | Partial | Measured material reconciliation and production cost. |
| FF-AUDIT-007 | Partial | Only accepted balance dispatches, including concurrent partial shipments. |
| FF-AUDIT-008 | Partial | Invoices, receivables, rate snapshots and period results reconcile. |
| FF-AUDIT-009 | Partial | Browser login, logout and account/grant revocation are verified. Full faculty role and resource boundary verification remains. |
| FF-AUDIT-010 | Partial | Bound broad queries and measure representative workload and Oracle plans. |
| FF-AUDIT-011 | Partial | Reproducible startup and current migration/calendar documentation. |
| FF-AUDIT-012 | Partial | Deadline and dependency impact, integrated scenarios and aggregate KPIs. |
| FF-AUDIT-013 | Partial | Routed, deduplicated notifications and approval coordination. |
| FF-AUDIT-014 | Partial | Exact pruning, objectives and limitations match code and experiments. |
| FF-AUDIT-015 | Partial | Demo-only affordances and normal-role navigation verified in browser. |
| FF-AUDIT-016 | Partial | Required diagrams, benchmark matrix, operator guide and academic evidence. |

## Cross-cutting acceptance

- [ ] Verify fresh schema, supported upgrades and preserved pre-existing records and commitments. Verify disposable Oracle recovery separately from H2.
- [ ] Verify transactional integrity, invalid transitions, rollback, concurrent commitments, receipt/dispatch/payment replay, and isolated simulations.
- [ ] Verify authentication, expiry and revocation, department/resource permissions and auditable decisions, including direct API tests.
- [ ] Measure representative reads, contention and optimiser runs with dataset size, baseline, feasibility, objective, budget, timing and limitations.
- [ ] Verify responsive and keyboard-accessible normal entry points using fictional roles and data.
- [ ] Publish setup, deployment, environment separation, health, recovery, relational design and ER, normalisation, PL/SQL ownership, API, permissions, lifecycle, concurrency, inventory, profit, algorithms, tests, operator/demo, limitations, syllabus and viva documentation.
- [ ] Demonstrate the uninterrupted setup-to-sandbox faculty workflow and reconcile material quantity/value, labour and machine costs, invoices, receipts and balances.
- [ ] Verify the complete backend suite, frontend production build, status, migration chain and checkpoint history at the final revision.
