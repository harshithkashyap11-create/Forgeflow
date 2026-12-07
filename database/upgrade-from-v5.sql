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
