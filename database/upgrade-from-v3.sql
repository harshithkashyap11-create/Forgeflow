WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE
    rows_found NUMBER;
BEGIN
    SELECT COUNT(*) INTO rows_found FROM factory_planning_state WHERE factory_id=1;
    IF rows_found <> 1 THEN
        RAISE_APPLICATION_ERROR(-20001, 'Missing the existing factory planning row.');
    END IF;
    SELECT COUNT(*) INTO rows_found FROM employee_accounts WHERE 1=0;
    SELECT COUNT(*) INTO rows_found FROM workforce_audit WHERE 1=0;
END;
/
@@migrations/_history.sql
@@migrations/_to_v005.sql
