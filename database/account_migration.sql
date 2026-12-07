-- Apply once to an existing Oracle application schema. No accounts or passwords are created.
CREATE TABLE employee_accounts (
    username VARCHAR2(100) PRIMARY KEY,
    employee_id NUMBER(19) NOT NULL REFERENCES employees(id),
    password_hash VARCHAR2(100) NOT NULL,
    role VARCHAR2(20) NOT NULL CHECK (role IN ('WORKER','SUPERVISOR','MANAGER','EXECUTIVE')),
    enabled NUMBER(10) NOT NULL CHECK (enabled IN (0,1))
);
