CREATE TABLE order_selection_reviews (
    id NUMBER(19) PRIMARY KEY,
    planning_version NUMBER(19) NOT NULL,
    algorithm VARCHAR2(40 CHAR) NOT NULL,
    proposed_by VARCHAR2(100 CHAR) NOT NULL,
    proposed_epoch NUMBER(19) NOT NULL,
    approved_by VARCHAR2(100 CHAR),
    approved_epoch NUMBER(19),
    result_json CLOB NOT NULL
);
