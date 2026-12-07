WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@prototype_schema.sql
@@workforce_migration.sql
@@account_migration.sql
INSERT INTO factory_planning_state VALUES (1, 0);
COMMIT;
@@migrations/_history.sql
@@migrations/_to_v005.sql
