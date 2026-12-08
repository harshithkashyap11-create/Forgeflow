CREATE TABLE factory_scenario_inputs (
    scenario_id NUMBER(19) PRIMARY KEY REFERENCES factory_scenarios(id),
    policy_version VARCHAR2(40 CHAR) NOT NULL,
    captured_epoch NUMBER(19) NOT NULL,
    input_json CLOB NOT NULL
);
