WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V012__factory_profile.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (12,'Versioned factory profile');
COMMIT;
@@migrations/V013__employee_availability.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (13,'Employee qualifications and dated leave');
COMMIT;
@@migrations/V014__operational_responsibilities.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (14,'Department-scoped operational responsibilities');
COMMIT;
