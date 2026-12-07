-- Run only from a new, empty FF_TEST_ schema. This file is called by upgrade checks.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE
  owner_name VARCHAR2(128); session_name VARCHAR2(128); n NUMBER;
BEGIN
  owner_name := SYS_CONTEXT('USERENV','CURRENT_SCHEMA');
  session_name := SYS_CONTEXT('USERENV','SESSION_USER');
  SELECT COUNT(*) INTO n FROM user_tables;
  IF owner_name NOT LIKE 'FF\_TEST\_%' ESCAPE '\' OR owner_name <> session_name OR n <> 0 THEN
    RAISE_APPLICATION_ERROR(-20110,'Use a new empty FF_TEST_ schema connected as its owner');
  END IF;
END;
/
@@../prototype_schema.sql
@@../workforce_migration.sql
@@../account_migration.sql
@@../prototype_seed.sql
INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled)
VALUES ('legacy-check',1,'fictional-hash','SUPERVISOR',1);
INSERT INTO assignment_audit (assignment_id,work_order,actor,action,recorded_at)
SELECT id,work_order,'legacy-check','CREATED',TIMESTAMP '2027-01-01 10:00:00' FROM assignments WHERE work_order='CUT-1042';
COMMIT;
