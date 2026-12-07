WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V014__operational_responsibilities.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (14,'Department-scoped operational responsibilities');
COMMIT;
