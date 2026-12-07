-- Existing wall-clock columns are retained for a reviewed, data-preserving transition.
ALTER TABLE assignments ADD start_epoch NUMBER(19);
ALTER TABLE assignments ADD end_epoch NUMBER(19);
CREATE TABLE factory_time_config (
    factory_id NUMBER(19) PRIMARY KEY REFERENCES factory_planning_state(factory_id),
    zone_id VARCHAR2(100 CHAR) NOT NULL
);
CREATE TABLE factory_overnight_shifts (
    name VARCHAR2(100 CHAR) PRIMARY KEY,
    shift_start VARCHAR2(5) NOT NULL,
    shift_end VARCHAR2(5) NOT NULL,
    CHECK (shift_start > shift_end)
);
CREATE TABLE factory_shift_breaks (
    shift_start VARCHAR2(5) NOT NULL,
    shift_end VARCHAR2(5) NOT NULL,
    break_start VARCHAR2(5) NOT NULL,
    break_end VARCHAR2(5) NOT NULL,
    PRIMARY KEY (shift_start,shift_end,break_start,break_end)
);
CREATE TABLE factory_holidays (
    holiday_date DATE PRIMARY KEY,
    description VARCHAR2(100 CHAR) NOT NULL
);
