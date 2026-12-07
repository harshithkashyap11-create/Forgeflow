CREATE TABLE products (
    code VARCHAR2(40 CHAR) PRIMARY KEY
);

CREATE TABLE product_revisions (
    id NUMBER(19) PRIMARY KEY,
    product_code VARCHAR2(40 CHAR) NOT NULL REFERENCES products(code),
    revision NUMBER(10) NOT NULL CHECK (revision > 0),
    name VARCHAR2(100 CHAR) NOT NULL,
    created_epoch NUMBER(19) NOT NULL,
    actor VARCHAR2(100 CHAR) NOT NULL,
    UNIQUE (product_code,revision)
);

CREATE TABLE product_components (
    revision_id NUMBER(19) NOT NULL REFERENCES product_revisions(id),
    component_code VARCHAR2(40 CHAR) NOT NULL,
    position_no NUMBER(10) NOT NULL,
    material_code VARCHAR2(40 CHAR) NOT NULL,
    grade VARCHAR2(40 CHAR) NOT NULL,
    profile VARCHAR2(60 CHAR) NOT NULL,
    length_mm NUMBER(10) NOT NULL CHECK (length_mm BETWEEN 1 AND 1000000),
    quantity NUMBER(10) NOT NULL CHECK (quantity BETWEEN 1 AND 2000),
    material_cost_per_meter NUMBER(15,2) NOT NULL CHECK (material_cost_per_meter >= 0),
    PRIMARY KEY (revision_id,component_code),
    UNIQUE (revision_id,position_no)
);

CREATE TABLE product_operations (
    revision_id NUMBER(19) NOT NULL REFERENCES product_revisions(id),
    operation_code VARCHAR2(40 CHAR) NOT NULL,
    position_no NUMBER(10) NOT NULL,
    skill_code VARCHAR2(100 CHAR) NOT NULL REFERENCES factory_skills(code),
    minutes_per_unit NUMBER(10) NOT NULL CHECK (minutes_per_unit BETWEEN 1 AND 1440),
    PRIMARY KEY (revision_id,operation_code),
    UNIQUE (revision_id,position_no)
);

CREATE TABLE product_route_edges (
    revision_id NUMBER(19) NOT NULL,
    operation_code VARCHAR2(40 CHAR) NOT NULL,
    predecessor_code VARCHAR2(40 CHAR) NOT NULL,
    PRIMARY KEY (revision_id,operation_code,predecessor_code),
    FOREIGN KEY (revision_id,operation_code) REFERENCES product_operations(revision_id,operation_code),
    FOREIGN KEY (revision_id,predecessor_code) REFERENCES product_operations(revision_id,operation_code),
    CHECK (operation_code <> predecessor_code)
);

CREATE TABLE product_order_specs (
    order_id NUMBER(19) PRIMARY KEY REFERENCES factory_orders(id),
    revision_id NUMBER(19) NOT NULL REFERENCES product_revisions(id),
    delivery_date DATE NOT NULL
);

CREATE TABLE product_quotations (
    order_id NUMBER(19) NOT NULL REFERENCES product_order_specs(order_id),
    quote_version NUMBER(10) NOT NULL,
    status VARCHAR2(12 CHAR) NOT NULL CHECK (status IN ('DRAFT','APPROVED','ACCEPTED','SUPERSEDED','REJECTED','CANCELLED','CONFIRMED')),
    valid_until DATE NOT NULL,
    price NUMBER(15,2) NOT NULL CHECK (price >= 0),
    material_cost NUMBER(15,2) NOT NULL CHECK (material_cost >= 0),
    labour_cost NUMBER(15,2) NOT NULL CHECK (labour_cost >= 0),
    machine_cost NUMBER(15,2) NOT NULL CHECK (machine_cost >= 0),
    other_cost NUMBER(15,2) NOT NULL CHECK (other_cost >= 0),
    rate_revision NUMBER(19) REFERENCES factory_profile_revisions(revision),
    planning_version NUMBER(19) NOT NULL,
    created_epoch NUMBER(19) NOT NULL,
    actor VARCHAR2(100 CHAR) NOT NULL,
    PRIMARY KEY (order_id,quote_version)
);
