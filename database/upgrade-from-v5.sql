WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V006__financial_ledger.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (6,'Order financial ledger');
COMMIT;
@@migrations/V007__stock_returns.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (7,'Stock returns');
COMMIT;
@@migrations/V008__assignment_instants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (8,'Assignment instants and factory calendar');
COMMIT;
@@migrations/V009__material_receipts.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (9,'Idempotent material receipts');
COMMIT;
@@migrations/V010__production_clock_instants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (10,'Production execution clock instants');
COMMIT;
@@migrations/V011__browser_session_revocation.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (11,'Browser session revocation');
COMMIT;
@@migrations/V012__factory_profile.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (12,'Versioned factory profile');
COMMIT;
@@migrations/V013__employee_availability.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (13,'Employee qualifications and dated leave');
COMMIT;
@@migrations/V014__operational_responsibilities.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (14,'Department-scoped operational responsibilities');
COMMIT;
