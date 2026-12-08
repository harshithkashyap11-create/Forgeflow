# Oracle database installation and upgrades

The application expects one private Oracle application schema with tablespace quota and privileges to connect and create tables, identity sequences, the machine capability view and the read-only reconciliation procedure. Use a distinct schema for a demo. The prototype requires the Oracle syntax used by the existing schema, including identity columns.

Run SQL*Plus or SQLcl **from the project's database directory** with the application schema connected. The scripts use paths relative to that directory.

| Version | Source |
| --- | --- |
| 1 | `prototype_schema.sql` |
| 2 | `workforce_migration.sql` |
| 3 | `account_migration.sql` |
| 4 | `migrations/V004__factory_journey.sql` |
| 5 | `migrations/V005__factory_catalog_data.sql` |
| 6 | `migrations/V006__financial_ledger.sql` |
| 7 | `migrations/V007__stock_returns.sql` |
| 8 | `migrations/V008__assignment_instants.sql` |
| 9 | `migrations/V009__material_receipts.sql` |
| 10 | `migrations/V010__production_clock_instants.sql` |
| 11 | `migrations/V011__browser_session_revocation.sql` |
| 12 | `migrations/V012__factory_profile.sql` |
| 13 | `migrations/V013__employee_availability.sql` |
| 14 | `migrations/V014__operational_responsibilities.sql` |
| 15 | `migrations/V015__product_catalogue.sql` |
| 16 | `migrations/V016__stock_specs.sql` |
| 17 | `migrations/V017__order_selection.sql` |
| 18 | `migrations/V018__procurement.sql` |
| 19 | Routed jobs, dependencies, stock reservations and bar measurements |
| 20 | Configured inspection, rework and shipment quantities |
| 21 | Invoice items and allocations |
| 22 | Saved Factory Sandbox scenarios |
| 23 | Worker progress, issues, review and notifications |
| 24 | Durable schedule and repair proposals |
| 25 | Executive reporting indexes and overhead ledger |
| 26 | Oracle production and fulfilment invariant procedure |
| 27 | Additional machine capabilities and a compatibility view for legacy machines |
| 28 | Versioned immutable inputs for newly saved Sandbox scenarios |
| 29 | Assignment execution event instants with an audit index |
| 30 | Measured rejected cuts and replacement plans linked to original batch bars |
| 31 | Terminal order lifecycle state and released routed commitments |

For an empty schema run `@install.sql`. It adds the one factory lock row and records the applied versions in `forgeflow_schema_history`. The optional `@demo.sql` adds known fictional passwords and records. Use it only immediately after a disposable install.

For a legacy installation, stop ForgeFlow writers, back up the schema and check that the existing tables match the scripts. If `WORKFORCE_AUDIT` is absent, apply version 2. If `EMPLOYEE_ACCOUNTS` is absent, apply version 3. An existing installation must already have its factory planning row. Run `@upgrade-from-v3.sql` once (it now applies versions 4 through 31). It creates the ledger, adds version 4 structures, and backfills departments, skills and shifts without changing resource IDs, accounts, assignments or commitments. Existing accounts keep their roles. Accounts start without factory authority after the upgrade, so bootstrap a new authorized manager username.

Verify with:

```sql
SELECT version_no, description, installed_at FROM forgeflow_schema_history ORDER BY version_no;
SELECT factory_id, planning_version FROM factory_planning_state;
```

For a schema already at version 5 through 26, stop writers, back up and run the corresponding `@upgrade-from-vNN.sql` once, where `NN` is the installed version. Inspect the schema history before applying the script.

Oracle DDL commits implicitly. If a script stops partway, inspect the schema and ledger before applying any further DDL. Restore the stopped factory from its backup or reconcile the schema with an operator-reviewed forward repair. Do not repeat a partially applied script blindly. Version 4 adds new data that cannot be dropped without losing its history.

Set these environment variables for the persistent app:

| Variable | Example or meaning |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `oracle` |
| `FORGEFLOW_DB_URL` | `jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1` |
| `FORGEFLOW_DB_USER` | Private application schema |
| `FORGEFLOW_DB_PASSWORD` | Schema password |
| `FORGEFLOW_FACTORY_ZONE` | Optional IANA zone, defaults to `Asia/Kolkata` |

## First manager without demo credentials

A non-demo factory needs an existing employee row before bootstrapping. For a new empty schema, insert the initial manager's employee record using a configured department, skill and shift. Run the offline bootstrap from a terminal with the Oracle environment above. It prompts for the password without echoing it, checks whether an enabled factory manager already exists and records an audit event. It does not start a web listener. Use a new username and the actual employee ID.

```sh
(cd backend && ./mvnw -DskipTests package)
java -Dloader.main=com.forgeflow.auth.BootstrapManager \
  -cp backend/target/forgeflow-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher 1 factory-manager
```

The manager can then provision other accounts from **Factory setup**. Keep any demo schemas and passwords separate from persistent factory records.

Schedule and repair reviews are durable, with their owner, captured planning version, proposal and approval state. Factory Sandbox separately stores its assumptions and candidate results. See the [ER diagram](ER_DIAGRAM.md), [Oracle verification](ORACLE_VERIFICATION.md) and [recovery instructions](OPERATIONS.md).

## Legacy assignment and production times

On startup, the application takes the planning lock and converts missing assignment instants and legacy active starts from the configured historical factory zone. It records execution start times as epoch seconds and accumulates elapsed time by subtracting instants. Paused and completed runs retain their recorded totals. When a legacy start is ambiguous, nonexistent or subsecond, all data changes in that migration transaction roll back. This also applies when assignment instants were populated before the version 10 upgrade. Oracle schema changes have their own commit boundary.

Before upgrading, stop all writers, back up the schema, and establish the zone used for the legacy records. If the application reports an ambiguous active clock, use reliable operational evidence to establish its exact instant and resolve it in a reviewed maintenance transaction. An operator who establishes the correct UTC start can set `active_epoch` and clear `active_since` together for the affected assignment. Preserve its accumulated `active_seconds`; that is the time from earlier completed intervals. With the Oracle connection environment above and a JDK 21, build the application and run:

```sh
(cd backend && ./mvnw -DskipTests package)
java -Dloader.main=com.forgeflow.factorytime.LegacyTimestampCheck \
  -cp backend/target/forgeflow-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher Asia/Kolkata
```

This reads each assignment start and end without changing rows. It reports endpoints in a daylight-saving gap or overlap, returns exit status 1 if any require review, 0 if none do, and 2 for setup or query errors. It does not print connection errors, which can contain credentials. Its result depends on the JDK time-zone database and the supplied historical zone. A zero status only checks individual assignment endpoints: it does **not** prove the zone is historically correct, check other timestamp columns, detect all interval or resource conflicts, or migrate data. Resolve reported records from reliable historical evidence; do not choose an offset by guesswork. This utility and the Oracle JDBC query have not been verified against Oracle in this environment.

The return ledger is authoritative alongside the stock status: `stock_units.status='AVAILABLE'` alone includes returned units; exclude IDs present in `stock_returns` when calculating on-hand or available inventory. A return carries the entire original unit cost, not a supplier refund. Financial entries use fixed-precision signed amounts, globally unique original references and a unique reversal link; payments do not affect modeled contribution.

Every new `POST /api/v1/factory/stock` requires a unique `receiptReference`, independent of the supplier lot in `origin`. API clients must persist the reference and original payload before submission and reuse both on retry. Omitting the reference returns HTTP 400 before stock changes. A changed payload for an existing reference returns HTTP 409. Replaying a matching payload returns the original first stock ID and unit count. The warehouse form keeps a pending submission per signed-in account and browser origin and clears it on acknowledgement. Historical receipts without a reference remain valid stock; there is no safe way to infer their operation identities. Reconcile an unacknowledged historical delivery against the ledger before resubmitting it with a new reference.

See [Oracle integration verification](ORACLE_VERIFICATION.md) for isolated fresh-install and upgrade checks, transaction tests and read-only reconciliation assertions.

For an installed v27 database, stop ForgeFlow writers and back up the schema, then run `@upgrade-from-v27.sql`. The migration creates `factory_scenario_inputs` and leaves historical scenario rows untouched. There is no backfill because their original planning inputs were not recorded. Oracle commits the DDL independently. If the migration stops after the table is created, review the applied DDL and recover using the operator backup before retrying. The disposable upgrade witness is `@verification/check-v27-upgrade.sql` and expects its own v27 schema.

For a v28 schema, run `@upgrade-from-v28.sql` with the application stopped. Historical wall-clock audit rows retain their original values. New production events also capture the epoch instant.

For v29, apply `@upgrade-from-v29.sql` with writers stopped. Earlier measured bars retain their original scrap and output rows. New rejects have their own dispositions. Their measured length contributes to the aggregate scrap used by reconciliation.

For v30, apply `@upgrade-from-v30.sql` with writers stopped. The new lifecycle columns are nullable and preserve the prior order and batch states. Historical orders retain their existing statuses until an authorized transition.
