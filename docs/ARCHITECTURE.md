# Architecture

ForgeFlow runs as one Spring Boot application serving a React and Bootstrap workspace. Oracle owns operational data. The disposable H2 demo exercises the same services with fictional data.

| Module | Responsibility |
| --- | --- |
| Authentication and workforce | BCrypt accounts, revocable browser sessions, department permissions, factory profile, employee and machine capabilities, shifts, breaks, leave, holidays and disruptions |
| Commercial | Immutable published product and BOM revisions, operation dependency graph, quote versions and stock-and-capacity selection reviews |
| Materials | Compatible supply, purchase approval and inspected receipts, physical units and stock movements, finite cutting, measured consumption and remnant lineage |
| Production | Routed commitments, employee and machine exclusivity, work clocks, progress and issues, versioned schedule and repair reviews |
| Fulfilment and finance | Inspection and rework quantities, shipment reservations and delivery, invoice items, payments, allocations, expenses and reversals |
| Reporting and Sandbox | Role-routed inbox, period and order reporting, saved alternatives based on version-checked live inputs |

The browser obtains a session and CSRF token. The server resolves the current employee, account version, factory authority and responsibilities on requests. Existing Basic API clients retain their stateless endpoint access. See the [permission matrix](PERMISSION_MATRIX.md) and [API guide](API_GUIDE.md).

## Commitment protocol

A writer takes the `factory_planning_state(factory_id=1)` row lock first, resolves the actor and revalidates the affected rows. Assignment, stock, order and audit changes commit together. Half-open intervals permit adjacent reservations. Started and paused work retains exclusive execution rights even beyond its booked end.

Optimisation reads without the planning lock, checks the version surrounding its reads and calculation, then checks again at persistence or publication. A durable review captures its result, actor and version. Publication of a stale review fails and the operator regenerates it. The factory-wide lock serialises competing commitment writes.

Routed selection publishes jobs, predecessor links and exclusive stock reservations together. All cutting operations in a shared batch precede downstream material use. Completion consumes measured input and creates reusable remnants in the same transaction. A specialist records inspected quantities before Dispatch can reserve them. Invoice quantity is bounded by delivered quantity. [Relational model](ER_DIAGRAM.md) · [Cost and metrics](PROFITABILITY_MODEL.md)

The execution clock measures seconds between instants. Workspaces display factory-local civil times using the configured IANA time zone. Historical timestamps undergo an operator-reviewed migration when their instant cannot be inferred uniquely. [Database guide](DATABASE.md)

## Isolation and limitations

The Sandbox persists assumptions, captured planning version and candidate results in scenario tables. Simulation cannot publish production, purchase or financial records. Stored results can be reopened. The inputs refer to a version of the live model, so an old result cannot be recomputed after all underlying data has changed.

Application services own transaction boundaries. Oracle constraints and the read-only reconciliation procedure independently check selected invariants. The system models one factory, with bounded searches and a factory-wide write lock. Persistent deployment is documented in the [operator guide](OPERATIONS.md).
