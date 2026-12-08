ALTER TABLE factory_orders ADD lifecycle_status VARCHAR2(12 CHAR)
    CHECK (lifecycle_status IN ('CANCELLED','CLOSED'));
ALTER TABLE factory_orders ADD lifecycle_epoch NUMBER(19);
ALTER TABLE routed_batches ADD released_epoch NUMBER(19);
