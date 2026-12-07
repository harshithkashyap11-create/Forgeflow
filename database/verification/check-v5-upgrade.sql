-- Run in a different new empty disposable schema; create representative v5 data, then upgrade.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@v3-fixture.sql
@@../migrations/_history.sql
@@../migrations/V004__factory_journey.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (4,'Factory journey tables');
COMMIT;
@@../migrations/V005__factory_catalog_data.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (5,'Factory catalog backfill');
INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status,selling_price,quoted_cost) VALUES (901,'Legacy customer','LEGACY',3000,1,'PLANNED',2500,1200);
INSERT INTO stock_units (id,material,origin_ref,length_mm,cost,status) VALUES (901,'LEGACY','LEGACY-LOT',6000,600,'RESERVED');
INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm) VALUES (901,'APPROVED','FIRST_FIT',0,3);
INSERT INTO plan_orders (plan_id,order_id) VALUES (901,901);
INSERT INTO plan_bars (plan_id,stock_id,remnant_mm) VALUES (901,901,2997);
INSERT INTO plan_cuts (plan_id,stock_id,order_id,quantity) VALUES (901,901,901,1);
INSERT INTO stock_movements (stock_id,plan_id,action,actor,recorded_at) VALUES (901,901,'RESERVE','legacy-check',TIMESTAMP '2027-01-01 11:00:00');
COMMIT;
@@../upgrade-from-v5.sql
DECLARE n NUMBER;
BEGIN
 SELECT COUNT(*) INTO n FROM employee_accounts WHERE username='legacy-check' AND employee_id=1 AND password_hash='fictional-hash' AND role='SUPERVISOR' AND enabled=1;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20115,'Legacy account changed'); END IF;
 SELECT COUNT(*) INTO n FROM assignments WHERE work_order='CUT-1042' AND employee_id=1 AND machine_id=1 AND scheduled_start=TIMESTAMP '2027-01-12 10:00:00' AND scheduled_end=TIMESTAMP '2027-01-12 12:00:00' AND status='ASSIGNED';
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20116,'Legacy assignment changed'); END IF;
 SELECT COUNT(*) INTO n FROM stock_units s JOIN plan_bars b ON b.stock_id=s.id JOIN factory_plans p ON p.id=b.plan_id JOIN plan_orders o ON o.plan_id=p.id JOIN factory_orders f ON f.id=o.order_id
 WHERE s.id=901 AND s.status='RESERVED' AND s.length_mm=6000 AND s.cost=600 AND s.origin_ref='LEGACY-LOT' AND p.id=901 AND p.status='APPROVED' AND b.remnant_mm=2997 AND f.id=901 AND f.status='PLANNED' AND f.selling_price=2500;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20117,'Legacy stock or plan commitment changed'); END IF;
 SELECT COUNT(*) INTO n FROM plan_cuts WHERE plan_id=901 AND stock_id=901 AND order_id=901 AND quantity=1;
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20118,'Legacy plan cuts changed'); END IF;
 SELECT COUNT(*) INTO n FROM stock_movements WHERE stock_id=901 AND plan_id=901 AND action='RESERVE' AND actor='legacy-check';
 IF n<>1 THEN RAISE_APPLICATION_ERROR(-20119,'Legacy stock movement changed'); END IF;
 SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no BETWEEN 1 AND 9;
 IF n<>9 THEN RAISE_APPLICATION_ERROR(-20120,'Unexpected schema history'); END IF;
END;
/
EXIT SUCCESS
