ALTER TABLE production_runs ADD active_epoch NUMBER(19);
ALTER TABLE production_runs ADD CONSTRAINT ck_production_clock_source
    CHECK (active_since IS NULL OR active_epoch IS NULL);
