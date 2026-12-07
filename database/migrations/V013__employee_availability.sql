CREATE TABLE employee_additional_skills (
    employee_id NUMBER(19) NOT NULL REFERENCES employees(id),
    skill_code VARCHAR2(100 CHAR) NOT NULL REFERENCES factory_skills(code),
    PRIMARY KEY (employee_id, skill_code)
);

CREATE TABLE employee_leave_days (
    employee_id NUMBER(19) NOT NULL REFERENCES employees(id),
    leave_date DATE NOT NULL,
    reason VARCHAR2(250 CHAR) NOT NULL,
    PRIMARY KEY (employee_id, leave_date)
);
