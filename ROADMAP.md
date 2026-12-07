# ForgeFlow roadmap

| Week | Delivered scope | Remaining limits |
| --- | --- | --- |
| 6 · Factory journey | Enquiry, quote, approval, receipt, cutting proposal, reservation, publication, assignment, execution, quality, dispatch and cost summary. Managers can configure employees and machines, add catalog entries, and provision or disable accounts. Oracle install and upgrade scripts are versioned. | Same-day shifts, one skill per resource and a single manufacturing department. Catalog entries are additive and workforce changes are guarded individually. |
| 7 · Inventory and cutting | Traceable, individually received stock units, cross-order compatible demand, two Java packing heuristics, guarded reservations, movement history, reusable remnants and reconciled consumption. A plan can be cancelled before work starts. | Each order has one piece specification. Rework and arbitrary changes to a started batch are out of scope. Both packing strategies are heuristics. |
| 8 · Execution and disruptions | Published plans, qualified assignments, overlap suggestions, start/pause/resume/complete, inspections and full order dispatch. Planners can report outages and explicitly reassign unstarted work. Manager priority overrides are auditable and still obey availability. | Repair is a manual decision informed by the conflict message. Started work can pause and resume on its original resources after clearance. Failed inspection blocks dispatch. Split shipments and rework are not implemented. |
| 9 · Costing, scenarios and demo | Fixed-precision INR quotes, recorded material cost, conversion cost based on recorded active time, and modeled contribution at dispatch. A read-only stock scenario compares the baseline or a saved plan against a hypothetical stock withdrawal. The faculty guide covers the complete flow and rejected quality. | Contribution excludes tax, overhead, freight, cash receipts and accounting. Simulation models material availability only. It does not estimate changes to factory capacity or financial statements. |

The specification's broader roadmap includes procurement approvals, multiple manufacturing operations, automatic schedule repair, detailed accounting and exact-search algorithms. These remain beyond the Week 6–9 working scope.

### Current partial exact-search work

Bounded exact cutting comparison is available in the cutting planner; it does not solve finite or mixed stock. Production provides versioned schedule and disruption-repair previews and explicit publication. The scenario tab supports the same repair calculation without live writes. These are restricted single-day heuristics; see [scheduling notes](docs/algorithms/SCHEDULING.md). Future work includes per-job duration estimates, multi-day/dependency scheduling, persistent drafts and broader disruption propagation.

### Financial and return work in progress

Payments and expenses have an append-only ledger with full reversals and unique references. Whole available original units can be returned to suppliers; the linked return ledger excludes them from stock planning. An Oracle verification workflow and opt-in integration tests are prepared but have not been executed against Oracle. Stock/value reconciliation reporting, instant-based scheduling, overnight shifts, breaks and holidays remain unfinished.
