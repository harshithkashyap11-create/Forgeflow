# Prototype requirements

The first ForgeFlow prototype demonstrates order-aware bar cutting and transactional employee scheduling in a fictional, single-department fabrication shop.

## Production assignments

- A manager or supervisor can inspect the Cutting schedule, check a proposed assignment and confirm it.
- A proposed assignment specifies one work order, employee, exclusive machine and same-day interval within the employee’s shift.
- An employee and an exclusive machine each have at most one active assignment in any interval. Adjacent appointments share a boundary.
- Confirmation reevaluates current availability inside the planning transaction. On rejection, the user receives the cause and, when available, a later compatible slot within the same day and shift.
- A confirmed assignment is saved with its author. The audit event and the planning-version increment commit with it.

## Material cutting

- One request covers orders using the same compatible profile and stock length. Each order row supplies a reference, piece length and quantity.
- Every reported piece retains its order reference. Finished length, per-cut kerf and unused length reconcile per bar.
- Invalid or oversized requests are rejected. The result is an estimate and has no inventory effects.

The example uses manual seed data and a fixed demo date of 12 January 2027. The complete specification adds factory configuration, sales, inventory, work execution, quality, dispatch, finance and executive simulation in later phases.
