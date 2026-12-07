# Architecture

React and Bootstrap call a Spring Boot modular monolith. Spring serves the built frontend and enforces Basic authentication and CSRF for writes. An account resolves to an enabled employee and an explicit role, current department and factory authority. The H2 demo and Oracle use the same SQL extensions and business services.

- `auth` manages persistent BCrypt accounts and offline bootstrap. `workforce` manages people, catalogs and machines.
- `assignments` validates skill, machine availability, same-day shift, work-order material readiness and overlapping intervals. The production module uses this same service when committing or reassigning work.
- `factory` manages commercial orders, inventory planning, production, quality and reporting. `algorithms` has no Spring, database or frontend dependencies.

## Core records

| Records | Purpose |
| --- | --- |
| `employee_accounts`, `employees`, `machines`, catalog tables | Identity, authority, department, skill, shift and availability. Catalog names/codes are stored on employee and machine records for compatibility with legacy records. |
| `factory_orders`, `quality_inspections` | Commercial status, quote, demand, inspection and dispatch reference. A failed inspection is retained and blocks delivery. |
| `stock_units`, `stock_movements` | Exclusive received units, available/reserved/consumed state, parent stock, lot, carried cost and movement history. |
| `factory_plans`, `plan_orders`, `plan_bars`, `plan_cuts` | Immutable proposal contents, identified stock, quantity and remnant calculations, then approval and publication state. |
| `work_orders`, `assignments`, `resource_disruptions`, `production_runs` | Published commitments, dated resource slots, active outages and start or pause clock. One published cutting batch creates one cutting work order. |
| `order_financial_records`, `stock_returns` | Append-only payments, expenses, reversals and whole-unit supplier returns. |
| `factory_audit`, `assignment_audit`, `workforce_audit` | Attributable state changes committed with the work they describe. |

## Lock order and isolation

1. A write that can change planning state begins a JDBC transaction and locks `factory_planning_state(factory_id=1)` with `FOR UPDATE`.
2. With that row held, read credentials and resources as needed, recheck the state and update domain rows. Insert audit/movement rows and increment the planning version before committing. All writers that touch a commitment take the factory row first, including workforce changes and account provisioning.
3. Expensive packing happens outside the transaction. The proposal takes a version before reading demand and stock, checks it after reading, and verifies it under the lock before storing the plan. Approval checks the saved version, changes orders from approved to planned and reserves each available unit in the same transaction. Different drafts may show the same stock while they are unapproved. A stale draft is regenerated.
4. Scenarios read a bounded input snapshot and run the same Java packing code. Comparison against an approved or published plan adds its own reserved units to the hypothetical pool. The scenario never writes a proposal, reservation, audit event or planning version.

Serializing writers simplifies validation and makes a single shared resource safe across departments. The trade-off is one commitment writer per factory. A coarse version check can invalidate an unrelated draft and require regeneration. Reads and packing do not hold the planning lock. Assignment windows use half-open intervals. Started or paused work retains exclusive execution rights even if the scheduled end has passed.

## Cost and time

All money is decimal INR with a maximum of two fractional digits for posted quotes and unit costs. Material charged to an order is issued unit cost less reusable remnant value, allocated by the length it consumes including kerf. Rounding uses cumulative shares sorted by order ID so the total matches to the paisa. Remnants carry the balance at their original rate, with rounding on issue. The milestone assumes actual usage matches the recorded cut plan; there is no independent physical measurement input.

The estimated cost is recorded with the quote. Active production seconds are recorded across start, pause and resume. A batch splits measured time by finished piece length. The conversion amount uses a demo rate of INR 600 per active hour. Modeled contribution at dispatch is quoted revenue less material, recorded order expenses and modeled conversion. Payments are tracked separately and do not change contribution. The result excludes burden, wages and statutory profit. Financial references are unique across payments and expenses; corrections are full append-only reversals with a reason. A manager may then enter a new record with a new reference.

Schedules and operation timestamps use factory wall time in the configured IANA zone, default `Asia/Kolkata`. Keep that setting consistent across the deployment. Demo execution permits recording a scheduled assignment outside its time slot so the faculty walkthrough can run on any day. Exclusive resource checks still apply.

## Deployment boundaries

Basic credentials are only retained in the current page's memory. Mutating calls require a same-origin CSRF cookie and request token. The default listener binds to loopback. TLS, rate limiting, credential recovery and production monitoring are deployment work. The application models one factory, one cutting work order per batch and whole-order inspection/dispatch.

## Schedule proposals and scenarios

The standalone scheduling interface consumes a bounded, version-checked factory snapshot. The schedule and repair services calculate outside the lock and retain at most 256 temporary, owner-bound proposals apiece in server memory. Publication locks the factory row first, rechecks identity and snapshot version, and commits through the existing assignment validator and audit tables in one transaction. An informational disruption scenario runs the same repair calculation without retaining a proposal or changing database records. See [scheduling notes](algorithms/SCHEDULING.md) for scope, interruption and time limitations.

## Supplier returns

An Inventory operator or factory manager may return a whole, available original receipt to its supplier. The return ledger carries the original unit ID, length, lot and full original carrying cost through the linked stock record. A unique return row removes the unit from the planning pool; the underlying legacy status remains AVAILABLE and must always be interpreted together with `stock_returns`. Reserved units, consumed units and remnants are ineligible. Return insertion, audit, and version change share the planning lock and transaction. This records physical removal, not a supplier refund or accounting journal. A previously released reservation may be returned once it is available.
