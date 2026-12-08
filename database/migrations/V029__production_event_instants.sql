ALTER TABLE assignment_audit ADD event_epoch NUMBER(19);
CREATE INDEX assignment_audit_event ON assignment_audit (assignment_id, event_epoch);
