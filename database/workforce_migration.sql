-- Apply once to an existing ForgeFlow Oracle schema.
CREATE TABLE workforce_audit (
    actor VARCHAR2(100) NOT NULL,
    action VARCHAR2(30) NOT NULL,
    resource_id NUMBER(19) NOT NULL,
    recorded_at TIMESTAMP NOT NULL
);
