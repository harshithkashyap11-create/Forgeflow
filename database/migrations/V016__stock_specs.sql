ALTER TABLE stock_units ADD grade VARCHAR2(40 CHAR);
ALTER TABLE stock_units ADD profile VARCHAR2(60 CHAR);
ALTER TABLE stock_units ADD location VARCHAR2(100 CHAR);
ALTER TABLE stock_units ADD CONSTRAINT ck_stock_specs CHECK
    ((grade IS NULL AND profile IS NULL) OR (grade IS NOT NULL AND profile IS NOT NULL));

ALTER TABLE material_receipts ADD grade VARCHAR2(40 CHAR);
ALTER TABLE material_receipts ADD profile VARCHAR2(60 CHAR);
ALTER TABLE material_receipts ADD location VARCHAR2(100 CHAR);
CREATE INDEX stock_material_specs ON stock_units(material, grade, profile, status, length_mm);
