# Deployment and operator verification

Prepare separate Oracle schemas for production, disposable verification and any demo. Temporarily stop all application writers for upgrades. Capture the schema version, take a verified backup, run the script for that version and check the application health endpoint on loopback before opening traffic. The Oracle application profile expects HTTPS for browser cookies by default.

App configuration uses the Oracle connection environment variables in [the database guide](DATABASE.md). Set the runtime factory zone to the zone used for historical local timestamps. Keep the HTTP listener private behind the TLS endpoint. Preserve encrypted Oracle backups independently of the application host.

## Recovery rehearsal

Export an isolated populated schema using Data Pump or an equivalent platform-approved backup. Restore under a separate account in a disposable database. Use the same version of the DDL. Verify table counts, planning version, assignment instants, stock provenance, retained commercial records and invoice balances. Run the read-only reconciliation script and launch the application against the restored schema to confirm normal sign-in, reads and health. Record the Oracle build, scope, job output and elapsed time.

The Oracle Free Lite build used for verification could not complete full schema Data Pump export. It lacks the `libxdb.so` metadata dependency. Data-only export completed, while import failed on the XML catalogue view. Before real deployment, verify the production backup and restore mechanism on the intended Oracle distribution.

For a disposable fixture rehearsal, the repository includes an offline JDBC export/restore tool. It checks the connected owner, requires the `FF_TEST_` prefix, requires a preinstalled matching schema with only freshly installed baseline rows and validates restored foreign keys. It includes the schema history and restores the identity positions. Bootstrapped planning-state data is cleared as part of the guarded restore. The v31 drill restored 573 rows across 75 tables into a separately started Oracle Free Lite database. Export took 2.37 seconds and restore with constraint validation took 5.80 seconds. Starting the packaged app through health, authentication, workspace verification and two matching Sandbox replays took another 6 seconds. These fixture timings exclude database provisioning.

```sh
umask 077
# First set FORGEFLOW_DB_URL, FORGEFLOW_DB_USER and FORGEFLOW_DB_PASSWORD
# for the stopped disposable source. Use the locally installed Oracle driver.
java --class-path "$oracle_jdbc_jar" database/verification/recovery/FixtureRecovery.java export /private/new-fixture.bin
# Change connection variables to the separate preinstalled disposable destination.
java --class-path "$oracle_jdbc_jar" database/verification/recovery/FixtureRecovery.java restore /private/new-fixture.bin
```

Run `@verification/recovery/compare-invariants.sql` from `database/` as the disposable source owner and again as the restored owner. Compare the output for counts, assignment instants, stock provenance and value, terminal orders, delivered units, invoice value and scenario snapshots. Run `@verification/reconcile.sql` as the restored owner before starting the app. Fixture files contain database row values, including password hashes. Keep them in restricted storage outside the repository. The JDBC utility covers the ForgeFlow fixture tables. If restore fails during constraint or identity DDL, discard the disposable target and retry with a fresh installation. Use database backup tooling for operational recovery. [Oracle Data Pump API](https://docs.oracle.com/en/database/oracle/oracle-database/26/sutil/using-oracle-data-pump-api.html)

## Startup and recovery ownership

The database administrator owns backups, schema upgrades, restoration and the SQL reconciliation results. The ForgeFlow operator owns application configuration, writer shutdown, startup checks and the approval to resume work. Verify `GET /api/v1/health` on the private listener and sign in as an authorized operator to check the affected workspace.

A health response of 503 calls for checking the Oracle listener, credentials, schema version and application logs. If startup reports a factory-zone mismatch, use the configured zone from the migrated database and resolve any historical assignment ambiguity before restarting. If an upgrade stops after DDL or reconciliation fails, keep writes stopped and use the reviewed recovery process. Capture the error, source and restore schema versions, and the verified reconciliation results.

## Role workflow

- A factory manager uses **Factory setup** for workforce, machines, profile rates, approval thresholds and account responsibilities.
- Sales publishes a product enquiry from a catalogue revision. The manager publishes revisions under **Products**. Sales records the quote and customer acceptance under **Orders**.
- Procurement checks compatible stock before requesting vendor material. Inventory records only inspected, accepted stock under the purchase order.
- Management uses **Order selection** to verify stock, capacity and deadlines, then publishes assigned work and reservations. Review changes under **Production**.
- Workers use **Production** to inspect instructions, report issues, measure output and record progress. Supervisors review completed assignments.
- Quality records acceptance, rejection or rework against a configured inspection criterion. Dispatch reserves accepted quantities, releases shipments and records delivery.
- Finance issues invoices and allocates payments. The **Executive** tab presents period results and orders at risk.
- Managers and executives use **Sandbox** to save alternate scenarios. Scenario reports leave live commitments unchanged.
