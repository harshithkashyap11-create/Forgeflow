-- Fictional records for a disposable schema installed with install.sql.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE
    employees_found NUMBER;
BEGIN
    SELECT COUNT(*) INTO employees_found FROM employees;
    IF employees_found > 0 THEN
        RAISE_APPLICATION_ERROR(-20002, 'Demo requires a fresh, empty factory schema.');
    END IF;
END;
/
INSERT INTO employees VALUES (1, 'Ravi', 'Cutting', 'CUTTING', '09:00', '18:00');
INSERT INTO employees VALUES (2, 'Asha', 'Cutting', 'CUTTING', '09:00', '18:00');
INSERT INTO machines VALUES (1, 'Cutting saw 1', 'CUTTING', 1);
INSERT INTO machines VALUES (2, 'Cutting saw 2', 'CUTTING', 1);
INSERT INTO work_orders VALUES ('CUT-1042', 'CUT-1042 · Aluminium frame', 'CUTTING', 1);
INSERT INTO work_orders VALUES ('CUT-1048', 'CUT-1048 · Window profiles', 'CUTTING', 1);
INSERT INTO work_orders VALUES ('CUT-1049', 'CUT-1049 · Door sections', 'CUTTING', 1);
INSERT INTO work_orders VALUES ('CUT-1050', 'CUT-1050 · Brackets', 'CUTTING', 1);
INSERT INTO work_orders VALUES ('CUT-1051', 'CUT-1051 · Support rails', 'CUTTING', 1);
INSERT INTO assignments (work_order, employee_id, machine_id, scheduled_start, scheduled_end, status, created_by) VALUES ('CUT-1042', 1, 1, TIMESTAMP '2027-01-12 10:00:00', TIMESTAMP '2027-01-12 12:00:00', 'ASSIGNED', 'seed');
INSERT INTO employee_accounts (username, employee_id, password_hash, role, enabled, factory_scope)
VALUES ('manager',1,'$2b$12$DuyIpFy2NAgxnpVimHD8MOWCIK7xhrpUmRmsp0cq3uA6D6FFETVKm','MANAGER',1,1);
INSERT INTO employee_accounts (username, employee_id, password_hash, role, enabled)
SELECT 'supervisor',2,password_hash,'SUPERVISOR',1 FROM employee_accounts WHERE username='manager';
INSERT INTO employee_accounts (username, employee_id, password_hash, role, enabled)
SELECT 'worker',1,password_hash,'WORKER',1 FROM employee_accounts WHERE username='manager';
INSERT INTO employees VALUES (11, 'Meera (fictional)', 'Sales', 'CUTTING', '09:00', '18:00');
INSERT INTO employees VALUES (12, 'Dev (fictional)', 'Inventory', 'CUTTING', '09:00', '18:00');
INSERT INTO employees VALUES (13, 'Leena (fictional)', 'Dispatch', 'CUTTING', '09:00', '18:00');
INSERT INTO employees VALUES (14, 'Ira (fictional)', 'Executive', 'CUTTING', '09:00', '18:00');
INSERT INTO factory_departments VALUES ('Executive');
INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled,factory_scope) SELECT 'sales',11,password_hash,'WORKER',1,0 FROM employee_accounts WHERE username='worker';
INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled,factory_scope) SELECT 'inventory',12,password_hash,'WORKER',1,0 FROM employee_accounts WHERE username='worker';
INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled,factory_scope) SELECT 'dispatch',13,password_hash,'WORKER',1,0 FROM employee_accounts WHERE username='worker';
INSERT INTO employee_accounts (username,employee_id,password_hash,role,enabled,factory_scope) SELECT 'executive',14,password_hash,'EXECUTIVE',1,0 FROM employee_accounts WHERE username='worker';
COMMIT;
