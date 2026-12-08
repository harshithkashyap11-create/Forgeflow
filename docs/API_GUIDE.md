# Operator API and lifecycle guide

All paths below are under `/api/v1`. The authenticated principal supplies identity. The server checks the operation, department and resource ownership. Browser writes use the session cookie and the CSRF token returned by the session endpoints. For normal usage, the workspace chooses the available actions for the signed-in account. [Permission matrix](PERMISSION_MATRIX.md)

| Path family | Operator action and invariants |
| --- | --- |
| `/health`, `/session`, `/session/csrf` | Check health and obtain the active session and CSRF information |
| `/workforce/employees`, `/workforce/machines` | Set primary skill, additional capabilities and availability. Changes that invalidate confirmed assignments are rejected |
| `/workforce/accounts`, `/workforce/accounts/responsibilities` | Assign specialist responsibilities, provision accounts and revoke access through factory management |
| `/factory/products`, `/factory/product-enquiries` | Publish a BOM and operation graph, create an enquiry, create a quote and act on its explicit version |
| `/factory/order-selection`, `/factory/order-selection/{id}/approve` | Compare aggregate choices, check stock and capacity, and atomically publish an approved feasible assessment |
| `/factory/procurement/shortages/{orderId}`, `/factory/purchases`, `/factory/purchase-lines/{lineId}/receipts` | Check dimensional supply, request and approve a purchase, place it, and post inspected goods against outstanding quantity |
| `/factory/stock`, `/factory/stock/{id}/control`, `/factory/stock/{id}/return` | Receive, issue, quarantine, scrap, adjust or return individual physical units |
| `/factory/schedules`, `/factory/repairs`, `/factory/disruptions` | Preview, reopen and publish a versioned proposal. Record an actual disruption explicitly |
| `/factory/jobs/{id}` subpaths | Fetch instructions, start/pause/resume/complete work, submit cumulative progress, log issues and review completion or measure reserved stock |
| `/factory/orders/{id}/fulfilment`, `/quality`, `/rework`, `/shipments` | Inspect produced quantities, complete rework, reserve accepted units, release or cancel shipment, then confirm delivery |
| `/factory/orders/{id}/invoices`, `/financial-records`, `/cost` | Invoice delivered quantities, record and allocate receipts, reverse prior entries and inspect source costs |
| `/factory/notifications`, `/factory/executive`, `/factory/sandbox` | Read role-routed events, review a period and save versioned counterfactual comparisons |

Read-only methods use GET. Mutations use POST or PUT as declared by their controllers. Invalid inputs return 400. Missing credentials return 401, disallowed access returns 403, and state or stale-version conflicts return 409. Retain the receipt operation reference and original payload for retries. A same-reference stock receipt with equal normalized content returns its original stock identity. A changed payload yields 409. Unique commercial and payment references prevent a second posting.

The product flow is enquiry → quote version → internal approval → customer acceptance → selected and confirmed → scheduled and produced → inspected → shipped → delivered. An amended quote returns to approval. Rework returns its quantity to inspection. Accepted quantities can move independently through partial shipment and delivery. A delivered quantity can be billed independently of a receipt or its allocation. Legacy cut-to-length endpoints remain applicable to simple piece orders.

Published product routes must include a `CUTTING` operation. Cutting operations may depend on earlier cutting operations. Every non-cutting operation waits for all cutting operations in its shared batch and for the recorded bar measurements to reconcile. Unknown predecessors, cycles and a non-cutting predecessor of a cutting operation are rejected at publication. Existing revisions and orders remain readable. Use a corrected revision for a new enquiry if a legacy route violates this rule. Planning identifies the affected order and leaves its historical revision and commitments intact.

Fulfilment and the factory workspace expose a `qualityState` for produced orders. It distinguishes initial inspection, pending rework, completed rework awaiting inspection, full acceptance, partial acceptance after final disposition and complete rejection. Counts show all outstanding stages when more than one applies. Shipment availability uses accepted, unreserved quantities.

Order-selection reviews include the original aggregate knapsack and sequential results, the set selected for publication, and the outcomes and findings for evaluated sets. Factory managers can create and publish reviews. Sales can read their commercial evidence, including material and scheduling findings, with stock-unit and resource placements withheld. The publication endpoint rechecks the planning version and slot times under the existing lock.

`GET /factory/sandbox/{id}/replay` runs the saved bounded decision policy from the versioned snapshot and returns a comparison with the saved report. New scenarios expose capture time and policy. Reports retain quote amounts, resource inputs, availability, units, policy limits and historical currency. Historical results with no snapshot are viewable. Replay returns an explicit status for missing inputs, unsupported policy, interruption and comparison results.

`GET /factory/orders/{id}/cost-comparison` returns the full-order and delivered-quantity bases, captured quote version, component recording states and the source material, work and expense references. The executive report includes its calculation time and uses current records when attributing costs to period invoices.

The routed measurement request accepts an optional `rejected` list with actual lengths, quantities and reasons. Every planned piece must have an accepted or rejected disposition. Authorized Cutting supervisors and the factory manager can record measurements for in-progress Cutting work within their scope. Managers review and reserve replacement bars through `GET` and `POST /factory/routed-batches/{id}/replacement`. A confirmation uses the reviewed planning version and reason. An identical retry returns the prior reservation. Downstream work waits for accepted replacement output and batch reconciliation.

Factory managers use `GET /factory/orders/{id}/impact` to review assignments, dependencies, stock, open purchases, shipments and finances. `POST /factory/orders/{id}/lifecycle` accepts action `CANCEL` or `CLOSE`, the reviewed version and a reason. Cancellation can release a single-order unstarted cutting or routed commitment. Started work and shared commitments require separate resolution. Closure requires recorded direct costs, full delivery, full invoicing and settlement. Closed orders retain their operational and financial history.
