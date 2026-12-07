@@V004__factory_journey.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (4,'Factory journey tables');
COMMIT;
@@V005__factory_catalog_data.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (5,'Factory catalog backfill');
COMMIT;
@@V006__financial_ledger.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (6,'Order financial ledger');
COMMIT;
@@V007__stock_returns.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (7,'Stock returns');
COMMIT;
@@V008__assignment_instants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (8,'Assignment instants and factory calendar');
COMMIT;
@@V009__material_receipts.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (9,'Idempotent material receipts');
COMMIT;
@@V010__production_clock_instants.sql
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (10,'Production execution clock instants');
COMMIT;
