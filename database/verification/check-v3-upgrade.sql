-- Run in a new empty disposable schema; this installs v3 fixture and upgrades it.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@verification/v3-fixture.sql
@upgrade-from-v3.sql
DECLARE n NUMBER;
BEGIN
 SELECT COUNT(*) INTO n FROM employee_accounts WHERE username='legacy-check' AND employee_id=1 AND password_hash='fictional-hash' AND role='SUPERVISOR' AND enabled=1 AND factory_scope=0;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20111,'Legacy account changed'); END IF;
 SELECT COUNT(*) INTO n FROM assignments WHERE work_order='CUT-1042' AND employee_id=1 AND machine_id=1 AND scheduled_start=TIMESTAMP '2027-01-12 10:00:00' AND scheduled_end=TIMESTAMP '2027-01-12 12:00:00' AND status='ASSIGNED';
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20112,'Legacy commitment changed'); END IF;
 SELECT COUNT(*) INTO n FROM assignment_audit WHERE work_order='CUT-1042' AND actor='legacy-check' AND action='CREATED';
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20113,'Legacy audit changed'); END IF;
 SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no BETWEEN 1 AND 28;
 IF n<>28 THEN RAISE_APPLICATION_ERROR(-20114,'Unexpected schema history'); END IF;
END;
/
EXIT SUCCESS
