# Scheduling and repair

`GreedyScheduler` deterministically considers jobs by code and picks the earliest feasible qualified employee and compatible machine pair. Employee ID and machine ID break ties. It uses instant arithmetic, half-open bookings, overnight shift windows, breaks, holidays and employee leave. A resource disruption removes the affected resource. Started or paused jobs block the corresponding resources for the planning window. A civil endpoint requires a unique instant in the factory zone.

The generic schedule preview accepts a shared duration for unscheduled simple work. The routed engine derives duration from BOM operation minutes and order quantity, limits each operation by its order deadline, and advances its start to the latest predecessor finish. Shared stock is measured and reconciled after all batch cutting operations finish, before downstream work. Inputs permit up to seven days, an individual job duration of at most one day, 200 jobs and each resource list at most 200, and 5,000 existing bookings. The scheduling strategy stops after 2,000,000 operation checks or interruption.

The greedy strategy may leave feasible work unscheduled for a different ordering or window. The reason distinguishes a missing eligible resource, lack of a slot and an interrupted or capped search. A conservative uncapped bound for repeated scans over candidates and existing placements is O(J × E × M × W × (B + J)²), with J jobs, E employees, M machines, W shift windows per resource and B existing bookings. Memory is O(J + E + M + B) excluding the bounded availability windows.

## Repair

Repair supports employee and machine exclusions, material delays and duration extensions. It selects affected unstarted assignments, follows stored downstream dependencies and reports original/proposed slots, changed resources and unresolved work. Started and paused assignments are protected. A real disruption and a repair proposal are separate records. The target operation and its successors may remain unresolved if the new window has insufficient capacity.

The version-checked preview stores the reviewed result durably. Publication takes the factory lock, rejects a stale, incomplete or expired review, revalidates skills and availability, replaces unstarted assignments and records actor, reason and links in one transaction. Manual conflict suggestions return a time for the requested pair. Repair considers other eligible pairs and presents the resources in its result.

The bounded Factory Sandbox applies hypothetical resource and material overrides separately from actual schedule or repair publication. [Benchmark results](../BENCHMARK_REPORT.md)
