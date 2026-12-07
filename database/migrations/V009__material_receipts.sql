CREATE TABLE material_receipts (
    receipt_ref VARCHAR2(100 CHAR) PRIMARY KEY,
    material VARCHAR2(40 CHAR) NOT NULL,
    origin_ref VARCHAR2(100 CHAR) NOT NULL,
    length_mm NUMBER(10) NOT NULL CHECK (length_mm BETWEEN 1 AND 1000000),
    units NUMBER(10) NOT NULL CHECK (units BETWEEN 1 AND 200),
    unit_cost NUMBER(15,2) NOT NULL CHECK (unit_cost >= 0),
    first_stock_id NUMBER(19) NOT NULL REFERENCES stock_units(id)
);
