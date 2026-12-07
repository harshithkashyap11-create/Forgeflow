-- Fictional demo data. Run after prototype_schema.sql, then commit.
INSERT INTO factory_planning_state VALUES (1, 0);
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
COMMIT;
