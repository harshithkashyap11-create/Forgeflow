-- Run in a dedicated FF_TEST_ schema installed at v27. This script adds fictional data.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE owner_name VARCHAR2(128); n NUMBER;
BEGIN
  owner_name := SYS_CONTEXT('USERENV','CURRENT_SCHEMA');
  SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no BETWEEN 1 AND 27;
  IF owner_name NOT LIKE 'FF\_TEST\_%' ESCAPE '\' OR owner_name <> SYS_CONTEXT('USERENV','SESSION_USER') OR n <> 27 THEN
    RAISE_APPLICATION_ERROR(-20147,'Use a disposable FF_TEST_ schema installed at v27');
  END IF;
  SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no >= 28;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20148,'Schema has already advanced beyond v27'); END IF;
END;
/
INSERT INTO factory_scenarios (id,name,planning_version,created_by,created_epoch,result_json)
SELECT 847,'Historical input fixture',42,'fixture',1,'{"status":"LEGACY"}' FROM dual
WHERE NOT EXISTS (SELECT 1 FROM factory_scenarios WHERE id=847);
COMMIT;
@upgrade-from-v27.sql
DECLARE n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM factory_scenarios WHERE id=847 AND name='Historical input fixture'
    AND planning_version=42 AND DBMS_LOB.COMPARE(result_json,TO_CLOB('{"status":"LEGACY"}'))=0;
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20149,'Historical scenario changed'); END IF;
  SELECT COUNT(*) INTO n FROM factory_scenario_inputs WHERE scenario_id=847;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20150,'Historical scenario should have no replay inputs'); END IF;
END;
/
@verification/reconcile.sql
