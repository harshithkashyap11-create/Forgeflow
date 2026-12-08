CREATE TABLE factory_schedule_reviews (
    id VARCHAR2(36 CHAR) PRIMARY KEY,
    kind VARCHAR2(12 CHAR) NOT NULL CHECK (kind IN ('SCHEDULE','REPAIR')),
    owner VARCHAR2(100 CHAR) NOT NULL,
    planning_version NUMBER(19) NOT NULL,
    recorded_at TIMESTAMP NOT NULL,
    published_at TIMESTAMP,
    payload CLOB NOT NULL
);
CREATE INDEX schedule_reviews_owner ON factory_schedule_reviews(owner,kind,recorded_at);
