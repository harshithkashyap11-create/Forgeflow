CREATE TABLE routed_replacement_plans (
    id NUMBER(19) PRIMARY KEY,
    batch_id NUMBER(19) NOT NULL REFERENCES routed_batches(id),
    reviewed_version NUMBER(19) NOT NULL,
    actor VARCHAR2(100 CHAR) NOT NULL,
    reason VARCHAR2(250 CHAR) NOT NULL,
    recorded_at TIMESTAMP NOT NULL,
    UNIQUE (batch_id, reviewed_version)
);

ALTER TABLE routed_batch_bars ADD replacement_plan_id NUMBER(19) REFERENCES routed_replacement_plans(id);
CREATE INDEX routed_replacement_bars ON routed_batch_bars(replacement_plan_id);

CREATE TABLE routed_rejected_cuts (
    batch_id NUMBER(19) NOT NULL,
    stock_id NUMBER(19) NOT NULL,
    disposition_no NUMBER(10) NOT NULL,
    order_id NUMBER(19) NOT NULL,
    component_code VARCHAR2(40 CHAR) NOT NULL,
    length_mm NUMBER(10) NOT NULL CHECK (length_mm > 0),
    quantity NUMBER(10) NOT NULL CHECK (quantity > 0),
    reason VARCHAR2(250 CHAR) NOT NULL,
    PRIMARY KEY (batch_id, stock_id, disposition_no),
    FOREIGN KEY (batch_id, stock_id) REFERENCES routed_bar_measurements(batch_id,stock_id),
    FOREIGN KEY (batch_id, stock_id, order_id, component_code)
        REFERENCES routed_batch_cuts(batch_id,stock_id,order_id,component_code)
);

CREATE INDEX routed_rejected_order ON routed_rejected_cuts(batch_id,order_id,component_code);
