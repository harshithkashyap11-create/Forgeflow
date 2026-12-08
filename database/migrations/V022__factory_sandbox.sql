CREATE TABLE factory_scenarios (
    id NUMBER(19) PRIMARY KEY,
    name VARCHAR2(100 CHAR) NOT NULL,
    planning_version NUMBER(19) NOT NULL,
    created_by VARCHAR2(100 CHAR) NOT NULL,
    created_epoch NUMBER(19) NOT NULL,
    result_json CLOB NOT NULL
);
