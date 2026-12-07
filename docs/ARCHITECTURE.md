# Architecture and database design

A React and Bootstrap client calls a Spring Boot modular monolith. The static build can be served by Spring Boot. Vite is a development build tool and reverse proxy.

The assignments module coordinates JDBC queries and writes. The cutting module calls a Java strategy with no database or web dependency and returns a calculated plan. Spring Security authenticates database-backed employee accounts and checks their roles before requests reach planning controllers.

## Data model

| Record | Purpose |
| --- | --- |
| `factory_planning_state` | One factory row provides a database lock and a monotonic planning version. |
| `employees` | Stores names, department, skills and daily shift hours. |
| `machines` | Stores skills and availability for exclusive machines. |
| `work_orders` | Stores reference, required skill and a seeded material-readiness flag. |
| `assignments` | Links one work order, employee and machine to a scheduled time range and capture of the creation actor. |
| `assignment_audit` | Links a transactionally recorded creation event to its assignment. |

The project includes Oracle SQL for persistent operation. The default H2 demo runs locally without database setup and resets on process restart. The prototype uses SQL for reads and writes and Spring’s JDBC transaction manager for orchestration.

## Resource changes and lock ordering

Employee and machine creation and editing acquire the single factory planning row before reading active assignments or changing resources. Assignment confirmation uses the same lock, so participating transactions serialize the validation and write. Audit insertion and planning-version increment occur in the same transaction. The lock is acquired before resource and assignment reads/writes; all future commitment-changing operations must follow that order. This deliberately limits concurrent planning throughput to one writer per factory. No expensive cutting calculation runs under this lock.

Edits reject changes to an employee's skill, Cutting department or same-day shift, or a machine's skill or active state, when an assigned, in-progress or paused job would become invalid. An error identifies the affected work order and interval. Independent departments, skills and shifts and their own management workflows are not yet implemented.

## Current limits

- Accounts are stored with BCrypt password hashes and an employee link. The demo/test profiles seed fictional accounts. Account administration and bootstrap, persistent local development, department-derived scope, account recovery, SSO, rate limiting and production deployment configuration are future work. Planning accounts still have hard-coded Cutting scope.
- The UI keeps Basic authentication credentials only in page memory and uses a same-origin CSRF cookie and request token for changes. Use the local prototype on loopback. A network deployment requires TLS and production account management.
- Work order readiness is a seeded flag. Material reservation, order sourcing, quality and stock accounting belong to later phases.
- Schedule times are interpreted as factory-local timestamps. The prototype uses same-day daytime shifts and supports creation and conflict previews. Reassignment, lifecycle transitions and priority overrides require later audited workflows.
