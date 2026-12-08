-- Run in a new empty disposable schema, connected as its owner.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE owner_name VARCHAR2(128); session_name VARCHAR2(128); n NUMBER;
BEGIN
 owner_name:=SYS_CONTEXT('USERENV','CURRENT_SCHEMA'); session_name:=SYS_CONTEXT('USERENV','SESSION_USER');
 SELECT COUNT(*) INTO n FROM user_tables;
 IF owner_name NOT LIKE 'FF\_TEST\_%' ESCAPE '\' OR owner_name<>session_name OR n<>0 THEN
   RAISE_APPLICATION_ERROR(-20121,'Use a new empty FF_TEST_ schema connected as its owner');
 END IF;
END;
/
@install.sql
@demo.sql
DECLARE n NUMBER;
BEGIN
 SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no BETWEEN 1 AND 28;
 IF n<>28 THEN RAISE_APPLICATION_ERROR(-20122,'Fresh schema history incomplete'); END IF;
 SELECT COUNT(*) INTO n FROM factory_planning_state WHERE factory_id=1;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20123,'Factory lock row missing'); END IF;
 SELECT COUNT(*) INTO n FROM employee_accounts WHERE username='manager' AND enabled=1 AND factory_scope=1;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20124,'Demo manager missing'); END IF;
END;
/
@verification/reconcile.sql
