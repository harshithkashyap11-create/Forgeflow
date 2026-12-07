INSERT INTO factory_departments (name) SELECT DISTINCT department FROM employees;
INSERT INTO factory_departments (name) SELECT 'Cutting' FROM dual WHERE NOT EXISTS (SELECT 1 FROM factory_departments WHERE name = 'Cutting');
INSERT INTO factory_departments (name) SELECT 'Sales' FROM dual WHERE NOT EXISTS (SELECT 1 FROM factory_departments WHERE name = 'Sales');
INSERT INTO factory_departments (name) SELECT 'Inventory' FROM dual WHERE NOT EXISTS (SELECT 1 FROM factory_departments WHERE name = 'Inventory');
INSERT INTO factory_departments (name) SELECT 'Dispatch' FROM dual WHERE NOT EXISTS (SELECT 1 FROM factory_departments WHERE name = 'Dispatch');
INSERT INTO factory_skills (code) SELECT skill FROM employees UNION SELECT skill FROM machines UNION SELECT required_skill FROM work_orders;
INSERT INTO factory_skills (code) SELECT 'CUTTING' FROM dual WHERE NOT EXISTS (SELECT 1 FROM factory_skills WHERE code = 'CUTTING');
INSERT INTO factory_shifts VALUES ('Day shift', '09:00', '18:00');
INSERT INTO factory_shifts (name, shift_start, shift_end)
SELECT DISTINCT 'Legacy ' || shift_start || '-' || shift_end, shift_start, shift_end
FROM employees WHERE shift_start <> '09:00' OR shift_end <> '18:00';
COMMIT;
