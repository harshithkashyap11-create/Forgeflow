# Assignment conflict policy

Managers and supervisors can confirm assignments within the prototype Cutting department. Workers lack the planning role. The server derives the actor from the authenticated account.

The planning row is locked with `SELECT ... FOR UPDATE` before checking the current employee, machine, order and existing commitments. The overlap condition is `existing.start < proposed.end && existing.end > proposed.start`. Assigned, in-progress and paused work occupy the interval. Equal boundaries are valid.

An availability check is advisory. Confirmation starts a new transaction and repeats the checks under the lock. If successful, the transaction inserts the assignment and its audit event and increments the planning version. If any write fails, the transaction rolls back. Any future write that affects commitments must follow the same lock contract.

When a requested slot overlaps existing work, the suggested slot starts after the latest conflict ending and is checked against both the employee and the machine. The time remains on the proposed date and inside the employee’s shift. The planner has to submit it explicitly.


Reassignment keeps the original row and records its replacement and reason. The original is marked replaced in the same transaction that confirms the new assignment, so any validation or audit failure preserves the original booking. Only an assignment that has never started is eligible. A factory manager can explicitly approve a priority override, which records a separate audit event and still requires a valid slot.

A reported disruption prevents new assignments and blocks start, resume or completion with the unavailable resource. Workers can pause an affected active job. Supervisors resolve the disruption or reassign eligible unstarted jobs manually. Started and paused jobs retain execution exclusivity even after the scheduled interval ends.
