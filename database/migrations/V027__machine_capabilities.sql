CREATE TABLE machine_additional_skills (
    machine_id NUMBER(19) NOT NULL REFERENCES machines(id),
    skill_code VARCHAR2(100 CHAR) NOT NULL REFERENCES factory_skills(code),
    PRIMARY KEY (machine_id, skill_code)
);

CREATE VIEW factory_machine_capabilities AS
SELECT id AS machine_id, skill AS skill_code FROM machines
UNION ALL
SELECT s.machine_id, s.skill_code FROM machine_additional_skills s
JOIN machines m ON m.id=s.machine_id WHERE s.skill_code<>m.skill;
