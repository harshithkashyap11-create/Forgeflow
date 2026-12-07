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

For an empty schema run `@install.sql`. It adds the one factory lock row and records the applied versions in `forgeflow_schema_history`. The optional `@demo.sql` adds known fictional passwords and records. Use it only immediately after a disposable install.

For a legacy installation, stop ForgeFlow writers, back up the schema and check that the existing tables match the scripts. If `WORKFORCE_AUDIT` is absent, apply version 2. If `EMPLOYEE_ACCOUNTS` is absent, apply version 3. An existing installation must already have its factory planning row. Run `@upgrade-from-v3.sql` once. It creates the ledger, adds version 4 structures, and backfills departments, skills and shifts without changing resource IDs, accounts, assignments or commitments. Existing accounts keep their roles. Accounts start without factory authority after the upgrade, so bootstrap a new authorized manager username.

Verify with:

```sql
SELECT version_no, description, installed_at FROM forgeflow_schema_history ORDER BY version_no;
SELECT factory_id, planning_version FROM factory_planning_state;
```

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

Schedule and repair previews use the existing planning version, assignments and audit tables; this change adds no schema version or migration. Previews are temporary application memory, not durable database records. Existing installation and fresh-install scripts are unchanged. Oracle installation, upgrades and separate-transaction behavior still require verification against a real Oracle instance; H2 tests do not prove Oracle semantics.
