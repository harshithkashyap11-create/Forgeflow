CREATE TABLE invoices (
    id NUMBER(19) PRIMARY KEY,
    order_id NUMBER(19) NOT NULL REFERENCES factory_orders(id),
    reference VARCHAR2(100 CHAR) NOT NULL UNIQUE,
    status VARCHAR2(12 CHAR) NOT NULL CHECK (status IN ('ISSUED','REVERSED')),
    currency CHAR(3) NOT NULL,
    issued_date DATE NOT NULL,
    actor VARCHAR2(100 CHAR) NOT NULL,
    reversed_by VARCHAR2(100 CHAR),
    reversal_reason VARCHAR2(250 CHAR)
);

CREATE INDEX invoices_order ON invoices(order_id,status);

CREATE TABLE invoice_lines (
    invoice_id NUMBER(19) PRIMARY KEY REFERENCES invoices(id),
    quantity NUMBER(10) NOT NULL CHECK (quantity > 0),
    line_amount NUMBER(15,2) NOT NULL CHECK (line_amount >= 0)
);

CREATE TABLE invoice_payment_allocations (
    invoice_id NUMBER(19) NOT NULL REFERENCES invoices(id),
    payment_id NUMBER(19) NOT NULL REFERENCES order_financial_records(id),
    amount NUMBER(15,2) NOT NULL CHECK (amount > 0),
    actor VARCHAR2(100 CHAR) NOT NULL,
    allocated_at TIMESTAMP NOT NULL,
    PRIMARY KEY (invoice_id,payment_id)
);
