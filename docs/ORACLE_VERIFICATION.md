# Oracle integration verification

The historical v27 baseline verification at `c6a69cf` used Oracle AI Database Free Lite 23.26.4.0.0 and passed the fresh v27 installation, the v3 and v5 data-preservation fixtures, and all twenty-one independent v6–v26 upgrade entry points. Each independent upgrade installed its starting prefix into a new schema, set a planning version of 42, applied the appropriate upgrade script and verified schema history, planning version and reconciliation. The separate New York v9 fixture preserved 123 accumulated seconds and converted the active timestamp to 2024-11-03 04:30 UTC. SQL reconciliation passed on populated fixtures and the separate recovered schema. The recovered application passed health, authentication and operational reads. That recorded opt-in run covered twelve tests. Subsequent runs are tracked in the [checkpoint record](CHECKPOINTS.md). [Recovery instructions and Data Pump limitation](OPERATIONS.md)

## Isolation and credentials

An Oracle administrator should create **three new, empty, disposable schemas**, such as `FF_TEST_FRESH`, `FF_TEST_V3` and `FF_TEST_V5`, each with the privileges and quota described in [DATABASE.md](DATABASE.md). Connect as each schema owner, not through `ALTER SESSION SET CURRENT_SCHEMA`. Stop all other writers and never point this workflow at a real factory schema. The scripts check the `FF_TEST_` prefix, session owner and empty-table condition before creating the fixture schema. The Java tests check the prefix and session owner before writing. These checks are safeguards, not a substitute for isolation.

Use SQL*Plus or SQLcl interactively so that passwords are prompted without appearing in command arguments or shell history. Do not include credentials in the JDBC URL, scripts, logs or screenshots. To configure the Java run in a private shell, use the variables documented in [DATABASE.md](DATABASE.md); set the password interactively, for example:

```sh
read -r -s -p 'Disposable schema password: ' FORGEFLOW_DB_PASSWORD; printf '\n'
export FORGEFLOW_DB_PASSWORD
```

Set `FORGEFLOW_DB_USER` to `FF_TEST_FRESH` and `FORGEFLOW_DB_URL` to the Oracle JDBC URL without embedded credentials. Do not enable shell tracing. Avoid recording console output containing database connection details.

## Fresh installation and upgrades

Start SQL*Plus or SQLcl from the project's `database/` directory and connect interactively to each schema in turn. Each command exits the client with a nonzero status on SQL or OS failure; reconnect between runs.

1. In `FF_TEST_FRESH`, run `@verification/check-fresh.sql`. It checks the empty-schema guard, runs the ordinary fresh install and fictional demo seed, and asserts the schema history, manager and lock row, then runs reconciliation assertions.
2. In `FF_TEST_V3`, run `@verification/check-v3-upgrade.sql`. It creates a representative version 3 schema with an account, assignment and audit record, runs the existing version 3 upgrade, and asserts their values and history survive.
3. In `FF_TEST_V5`, run `@verification/check-v5-upgrade.sql`. It creates version 5 using the original versioned scripts, adds a fictional planned order, reserved unit, plan, cuts and movement, upgrades it, and checks those commitments and the legacy account and assignment. The version 5 fixture intentionally does not use the current fresh-install entry point, which already applies later versions.
4. Reconnect to each upgraded schema and run `@verification/reconcile.sql` with writers stopped. It checks selected stock movement, length, material value, return and financial-reversal invariants. The checks are assertions over the current rows, not a full accounting audit or proof of every historical workflow.

To verify version 9 with a live clock, install revision `d9e01df` and its demo seed in a separate empty disposable schema. Before starting the application, insert a legacy clock for the demo assignment:

```sql
INSERT INTO production_runs (assignment_id, active_since, active_seconds)
SELECT id, TIMESTAMP '2024-11-03 00:30:00', 123
FROM assignments WHERE work_order='CUT-1042';
COMMIT;
```

Run `@upgrade-from-v9.sql` from the current database directory. Start the upgraded application with `FORGEFLOW_FACTORY_ZONE=America/New_York` and check that the production run has `active_epoch=1730608200`, `active_since IS NULL` and `active_seconds=123`.

Oracle DDL commits implicitly. A failed script may leave a partial schema. Do not rerun it blindly: inspect the failure and recreate the **disposable** schema before retrying. The scripts create no production rollback mechanism. A real deployment needs a backup and an operator-reviewed recovery plan.

## Separate-transaction and rollback tests

With `FF_TEST_FRESH` seeded by the fresh check and the three database variables set for that schema, run:

```sh
(cd backend && FORGEFLOW_ORACLE_TEST=1 ./mvnw \
  -Dtest=OracleAssignmentRaceTest,OraclePublicationRaceTest,OracleFactoryTransactionVerificationTest,OracleProductCatalogueTest test)
```

The tests use actual service transactions and two worker threads for competing employee/machine assignments, stock reservations, schedule publication and repair publication. They assert that only one competing commitment succeeds. They also inject a temporary audit constraint to verify financial-record and planning-version rollback, and exercise product quoting, routed production, quality, concurrent partial dispatch, finance, Sandbox isolation and a fictional receipt, reservation, consumption, remnant, supplier return, payment, expense and contribution reconciliation. The audit constraint is created and dropped only in the disposable schema; Oracle DDL commits, so do not run that test on a real schema.

The verification tests leave some uniquely tagged fictional orders, stock, plans, financial records, audit rows and incremented planning versions in the test schema so that reconciliation can be inspected. They remove the temporary audit constraint and clean up the assignment, publication and repair race fixtures. On interruption, a temporary constraint or fixtures may remain; inspect the disposable schema or recreate it before retrying. No credentials are passed as Maven arguments. Run `@verification/reconcile.sql` again in `FF_TEST_FRESH` after the tests.

For an independent local check of the same stock, repair, rollback and financial test logic, run:

```sh
(cd backend && ./mvnw -Dtest=LocalFactoryTransactionVerificationTest test)
```

This uses H2 and is useful for catching regressions in the test logic and services. It is **not** an Oracle result. The default full backend suite skips the opt-in Oracle classes unless `FORGEFLOW_ORACLE_TEST=1` is present.

## Current v31 checkpoints

Fresh v31 and the v3 and v5 data-preservation upgrades were executed on independent disposable owners. Each v6–v30 entry point was run to v31 from its own starting schema. All twenty-five preserved the fixture planning version of 42 and passed reconciliation. A separate v27 historical scenario fixture preserved its saved result during the snapshot upgrade. The latest v31 fixture was restored into a separate Oracle Free Lite instance. Compare the restored metrics and run reconciliation before starting the restored application. The separate full-distribution Data Pump gate remains open because the available Free Lite image lacks the required XDB library.

Use a default factory zone owner for the operational tests and an independently initialized America/New_York owner for the clock suite.

```sh
(cd backend && FORGEFLOW_ORACLE_TEST=1 ./mvnw -B \
  -Dtest=OracleAssignmentRaceTest,OraclePublicationRaceTest,OracleFactoryTransactionVerificationTest,OracleProductCatalogueTest,OracleFulfilmentStatusTest,OracleMeasuredCutReplacementTest,OracleOrderCostComparisonTest,OracleOrderLifecycleTest test)
(cd backend && FORGEFLOW_ORACLE_TEST=1 ./mvnw -B -Dtest=OracleProductionClockTest test)
```

To run the measured workload, use a separate fresh v31 demo owner with the usual Oracle connection variables.

```sh
(cd backend && FORGEFLOW_ORACLE_WORKLOAD=1 ./mvnw -B -Dtest=OracleOperationalWorkloadTest test)
```

[Recovery procedure](OPERATIONS.md) · [Workload method and measurements](BENCHMARK_REPORT.md)

## Record results and clean up

Record the Oracle and JDBC versions, each script's exit status, test counts and the final reconciliation result, without credentials. Report any failures and partial cleanup. Once results are captured, have the administrator drop only the three disposable test schemas and their test data according to local policy; never drop or reset a production schema. If Oracle is unavailable, report all Oracle install, upgrade, transaction and reconciliation checks as unverified rather than substituting H2 results.
