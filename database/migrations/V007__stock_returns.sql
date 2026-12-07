-- A return row removes an intact received unit from the available pool.
CREATE TABLE stock_returns (
    stock_id NUMBER(19) PRIMARY KEY REFERENCES stock_units(id),
    return_ref VARCHAR2(100 CHAR) NOT NULL UNIQUE,
    reason VARCHAR2(250 CHAR) NOT NULL,
    actor VARCHAR2(100 CHAR) NOT NULL,
    recorded_at TIMESTAMP NOT NULL
);
