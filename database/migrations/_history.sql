CREATE TABLE forgeflow_schema_history (
    version_no NUMBER(10) PRIMARY KEY,
    description VARCHAR2(100 CHAR) NOT NULL,
    installed_at TIMESTAMP DEFAULT LOCALTIMESTAMP NOT NULL
);
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (1,'Original prototype schema');
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (2,'Workforce audit');
INSERT INTO forgeflow_schema_history(version_no,description) VALUES (3,'Employee accounts');
COMMIT;
