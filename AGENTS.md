# ForgeFlow — Development Instructions

## Product objective

Build an end-to-end manufacturing operations and optimisation platform for a small fabrication factory, serving employees, supervisors, managers and executives through one connected application.

## Approved technology stack

- Java
- Spring Boot
- HTML, CSS and JavaScript
- React
- Bootstrap
- SQL and PL/SQL
- Algorithms and data structures from the approved academic syllabus
- Standard Java and permitted framework facilities

Do not introduce additional application frameworks, AI, machine learning, IoT, specialised hardware or external optimisation solvers without explicit user approval.

## Product boundaries

- Target one factory initially.
- Focus on one-dimensional bar and profile cutting followed by assembly.
- Support the complete order-to-profit lifecycle.
- Do not build statutory accounting, payroll, physical machinery control or CAD systems.

## Architecture

- Use a modular monolithic Spring Boot application.
- Organise business logic by feature.
- Keep controllers thin.
- Keep algorithm implementations independent of database and UI dependencies.
- Use one authoritative relational database.
- Use descriptive Java class names and clear function names.
- Do not generate unnecessary empty files.

## Algorithm requirements

- Implement core optimisation algorithms independently.
- Provide an interface for each optimisation strategy.
- Establish a simple baseline before introducing advanced algorithms.
- Validate every generated solution.
- Document objectives, constraints, correctness assumptions and complexity.
- Never claim global optimality without sufficient evidence.

## Concurrency and assignment rules

- Prevent overlapping confirmed employee assignments.
- Prevent overlapping exclusive machine reservations.
- Prevent multiple active exclusive jobs for the same employee.
- Protect started and completed jobs from silent reassignment.
- Require explicit authorisation and an audit record for priority overrides.
- Acquire the shared factory planning lock before validating and changing persistent resource commitments.
- Validate the latest database state after acquiring the lock.
- Save related changes in one transaction.
- Reject stale production plans.
- Do not hold database locks during expensive optimisation calculations.

## Inventory rules

- Never reserve the same exclusive stock unit twice.
- Never permit negative available inventory.
- Consume original stock before creating resulting remnants.
- Track material origin and actual consumption.
- Maintain material quantity and cost reconciliation.

## Financial rules

- Use fixed-precision monetary arithmetic.
- Distinguish revenue, payments, contribution and operating profit.
- Do not double-count reusable stock, expenses or payments.
- Document all costing assumptions.

## Security rules

- Enforce permissions on the backend.
- Validate authenticated employee and department ownership.
- Do not trust user-submitted role or identity values.
- Use approved secure authentication facilities.
- Never invent cryptographic algorithms.
- Record important operational changes in audit history.

## Simulation rules

- Hypothetical scenarios must not alter actual orders, inventory, assignments or financial records.
- Clearly distinguish estimated and actual results.
- Validate scenario feasibility using the same decision engines.

## Testing requirements

- Test algorithms independently.
- Compare exact solvers against exhaustive small-instance references.
- Test concurrency using real separate database transactions.
- Test transaction rollback and invalid status transitions.
- Test the complete order-to-profit lifecycle.
- Never fabricate successful test results or benchmark numbers.

## Development workflow

For each implementation task:

1. Read the relevant task specification.
2. Inspect existing code and tests.
3. Implement the smallest complete feature.
4. Add appropriate correctness tests.
5. Compile and execute relevant tests.
6. Update documentation and syllabus mapping.
7. Report changed files, actual test outcomes and remaining limitations.

Do not automatically proceed to unrelated phases.

## Documentation

Maintain:

- README.md
- ROADMAP.md
- SYLLABUS_MAP.md
- Technical architecture
- Database design
- Assignment conflict policy
- Algorithm complexity analysis
- Security limitations
- Reproducible benchmark reports

Build functionality before visual polish. Build correctness before advanced optimisation.

