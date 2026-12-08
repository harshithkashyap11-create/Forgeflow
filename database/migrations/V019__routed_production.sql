CREATE TABLE routed_batches (
    id NUMBER(19) PRIMARY KEY REFERENCES order_selection_reviews(id),
    profile_revision NUMBER(19) REFERENCES factory_profile_revisions(revision),
    kerf_mm NUMBER(10) NOT NULL CHECK (kerf_mm >= 0),
    material_status VARCHAR2(12 CHAR) NOT NULL CHECK (material_status IN ('RESERVED','CONSUMED'))
);

CREATE TABLE routed_batch_orders (
    batch_id NUMBER(19) NOT NULL REFERENCES routed_batches(id),
    order_id NUMBER(19) NOT NULL UNIQUE REFERENCES product_order_specs(order_id),
    actual_material_cost NUMBER(15,2),
    PRIMARY KEY (batch_id,order_id)
);

CREATE TABLE routed_batch_bars (
    batch_id NUMBER(19) NOT NULL REFERENCES routed_batches(id),
    stock_id NUMBER(19) NOT NULL REFERENCES stock_units(id),
    planned_tail_mm NUMBER(10) NOT NULL CHECK (planned_tail_mm >= 0),
    scrap_mm NUMBER(10) CHECK (scrap_mm >= 0),
    scrap_value NUMBER(15,2) CHECK (scrap_value >= 0),
    PRIMARY KEY (batch_id,stock_id)
);

CREATE TABLE routed_batch_cuts (
    batch_id NUMBER(19) NOT NULL,
    stock_id NUMBER(19) NOT NULL,
    order_id NUMBER(19) NOT NULL,
    component_code VARCHAR2(40 CHAR) NOT NULL,
    length_mm NUMBER(10) NOT NULL CHECK (length_mm > 0),
    quantity NUMBER(10) NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (batch_id,stock_id,order_id,component_code),
    FOREIGN KEY (batch_id,stock_id) REFERENCES routed_batch_bars(batch_id,stock_id),
    FOREIGN KEY (batch_id,order_id) REFERENCES routed_batch_orders(batch_id,order_id)
);

CREATE TABLE routed_jobs (
    work_order VARCHAR2(30) PRIMARY KEY REFERENCES work_orders(code),
    batch_id NUMBER(19) NOT NULL,
    order_id NUMBER(19) NOT NULL,
    operation_code VARCHAR2(40 CHAR) NOT NULL,
    UNIQUE (order_id,operation_code),
    FOREIGN KEY (batch_id,order_id) REFERENCES routed_batch_orders(batch_id,order_id)
);

CREATE TABLE routed_job_dependencies (
    work_order VARCHAR2(30) NOT NULL REFERENCES routed_jobs(work_order),
    predecessor VARCHAR2(30) NOT NULL REFERENCES routed_jobs(work_order),
    PRIMARY KEY (work_order,predecessor),
    CHECK (work_order <> predecessor)
);

CREATE TABLE routed_bar_measurements (
    batch_id NUMBER(19) NOT NULL,
    stock_id NUMBER(19) NOT NULL,
    reusable_mm NUMBER(10) NOT NULL CHECK (reusable_mm >= 0),
    scrap_mm NUMBER(10) NOT NULL CHECK (scrap_mm >= 0),
    loss_mm NUMBER(10) NOT NULL CHECK (loss_mm >= 0),
    inspector VARCHAR2(100 CHAR) NOT NULL,
    measured_at TIMESTAMP NOT NULL,
    PRIMARY KEY (batch_id,stock_id),
    FOREIGN KEY (batch_id,stock_id) REFERENCES routed_batch_bars(batch_id,stock_id)
);

CREATE TABLE routed_measured_cuts (
    batch_id NUMBER(19) NOT NULL,
    stock_id NUMBER(19) NOT NULL,
    order_id NUMBER(19) NOT NULL,
    component_code VARCHAR2(40 CHAR) NOT NULL,
    length_mm NUMBER(10) NOT NULL CHECK (length_mm > 0),
    quantity NUMBER(10) NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (batch_id,stock_id,order_id,component_code),
    FOREIGN KEY (batch_id,stock_id) REFERENCES routed_bar_measurements(batch_id,stock_id),
    FOREIGN KEY (batch_id,stock_id,order_id,component_code) REFERENCES routed_batch_cuts(batch_id,stock_id,order_id,component_code)
);
