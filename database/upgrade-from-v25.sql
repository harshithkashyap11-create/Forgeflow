WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V026__audit_invariants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (26,'Independent PL/SQL operational reconciliation');
COMMIT;
