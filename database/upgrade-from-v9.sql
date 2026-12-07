WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V010__production_clock_instants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (10,'Production execution clock instants');
COMMIT;
