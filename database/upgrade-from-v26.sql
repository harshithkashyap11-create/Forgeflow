WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V027__machine_capabilities.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (27,'Multiple machine capabilities');
COMMIT;
@@migrations/_to_v028.sql
