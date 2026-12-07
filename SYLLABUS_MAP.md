# Syllabus mapping

| Topic | Prototype implementation |
| --- | --- |
| Design and analysis of algorithms | First-fit decreasing and independent solution validation in `GreedyCutting`. |
| Data structures | Lists retain cut order. Hash maps reconcile requested and planned pieces by order and length. |
| DBMS | Foreign keys and constraints, a row lock, atomic audit and version writes, protected resource changes, and rollback on failure. |
| Java and concurrency | Java records and strategy interfaces, JDBC, and independent transaction tests. |
| Full-stack development | React forms and visual schedules backed by Spring Boot REST APIs and role checks. |
| Mathematics | Half-open intervals, per-bar material accounting and finished-length utilisation. |

## Factory journey extension

| Topic | Verified implementation |
| --- | --- |
| Greedy heuristics and Java interfaces | `CuttingStrategy`, first fit and best fit decreasing, plus finite inventory placement and input reconciliation |
| Relational integrity and ACID | Stock movements, traced remnants, state changes and audit records committed inside JDBC transactions |
| Oracle SQL and PL/SQL | Versioned Oracle schema, DML backfill and migration preflight blocks |
| Concurrency | Competing approvals and resource assignments protected by the same locked factory record |
| React and accessibility | Role-based factory journey forms, field labels, operational status, conflict feedback and keyboard controls |

The bounded `ExactCutting` experiment demonstrates backtracking and a length-based lower bound for identical stock; see [cutting notes](docs/algorithms/CUTTING.md) for limits and measured cases.

`GreedyScheduler` demonstrates deterministic greedy allocation and conflict-aware interval scans. Schedule/repair publication demonstrates version checks, factory locking, transactions, rollback and audit; the H2 concurrency tests use separate transactions.
