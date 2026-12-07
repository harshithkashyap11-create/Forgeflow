WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@migrations/V018__procurement.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (18,'Suppliers, purchase orders and inspected receipts');
COMMIT;
