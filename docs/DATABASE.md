# Oracle database installation and upgrades

The application expects one private Oracle application schema with tablespace quota and privileges to connect and create tables and identity sequences. Use a distinct schema for a demo. The prototype requires the Oracle syntax used by the existing schema, including identity columns.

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

For an empty schema run `@install.sql`. It adds the one factory lock row and records the applied versions in `forgeflow_schema_history`. The optional `@demo.sql` adds known fictional passwords and records. Use it only immediately after a disposable install.

For a legacy installation, stop ForgeFlow writers, back up the schema and check that the existing tables match the scripts. If `WORKFORCE_AUDIT` is absent, apply version 2. If `EMPLOYEE_ACCOUNTS` is absent, apply version 3. An existing installation must already have its factory planning row. Run `@upgrade-from-v3.sql` once (it now applies versions 4 through 9). It creates the ledger, adds version 4 structures, and backfills departments, skills and shifts without changing resource IDs, accounts, assignments or commitments. Existing accounts keep their roles. Accounts start without factory authority after the upgrade, so bootstrap a new authorized manager username.

Verify with:

```sql
SELECT version_no, description, installed_at FROM forgeflow_schema_history ORDER BY version_no;
SELECT factory_id, planning_version FROM factory_planning_state;
```

For a schema already at version 5, 6, 7 or 8, stop writers, back up, and run the corresponding `@upgrade-from-v5.sql`, `@upgrade-from-v6.sql`, `@upgrade-from-v7.sql` or `@upgrade-from-v8.sql` once. Inspect the schema history and take a backup first. These new migrations have not yet been run against Oracle.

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

Schedule and repair previews use the existing planning version, assignments and audit tables; scheduling previews themselves add no schema version or migration. Previews are temporary application memory, not durable database records. Oracle installation, upgrades and separate-transaction behavior still require verification against a real Oracle instance; H2 tests do not prove Oracle semantics.

## Legacy assignment timestamp preflight (preparation only)

The assignment instant migration checks active production clock timestamps under the planning lock before it writes migrated assignment instants. If an active clock falls in an ambiguous or nonexistent factory-local time, migration stops and requires operator review. This check does not migrate production clocks or establish elapsed-time accuracy across time-zone transitions. Oracle behavior still requires verification.

Before designing or running a future instant migration, stop all writers and take a backup. Establish the IANA zone that was actually used for the legacy data; the current setting is not proof that it was always the same. With the Oracle connection environment above and a JDK 21, build the application and run:

```sh
(cd backend && ./mvnw -DskipTests package)
java -Dloader.main=com.forgeflow.factorytime.LegacyTimestampCheck \
  -cp backend/target/forgeflow-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher Asia/Kolkata
```

This reads each assignment start and end without changing rows. It reports endpoints in a daylight-saving gap or overlap, returns exit status 1 if any require review, 0 if none do, and 2 for setup or query errors. It does not print connection errors, which can contain credentials. Its result depends on the JDK time-zone database and the supplied historical zone. A zero status only checks individual assignment endpoints: it does **not** prove the zone is historically correct, check other timestamp columns, detect all interval or resource conflicts, or migrate data. Resolve reported records from reliable historical evidence; do not choose an offset by guesswork. This utility and the Oracle JDBC query have not been verified against Oracle in this environment.

The return ledger is authoritative alongside the stock status: `stock_units.status='AVAILABLE'` alone includes returned units; exclude IDs present in `stock_returns` when calculating on-hand or available inventory. A return carries the entire original unit cost, not a supplier refund. Financial entries use fixed-precision signed amounts, globally unique original references and a unique reversal link; payments do not affect modeled contribution.

Version 9 records optional receipt references independently of material lots. Reusing a reference with identical details returns the original stock IDs. Different details are rejected. The browser supplies a reference for each receipt; legacy API clients that omit it retain their previous behavior and must be updated to send one to obtain retry protection. Run `@upgrade-from-v8.sql` for a version 8 Oracle schema after the usual backup and writer shutdown. Oracle installation and upgrade scripts remain unverified against a live Oracle database.

See [Oracle integration verification](ORACLE_VERIFICATION.md) for isolated fresh-install and upgrade checks, transaction tests and read-only reconciliation assertions.
