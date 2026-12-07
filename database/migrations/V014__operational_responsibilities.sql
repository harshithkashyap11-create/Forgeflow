CREATE TABLE account_responsibilities (
    username VARCHAR2(60 CHAR) NOT NULL REFERENCES employee_accounts(username),
    responsibility VARCHAR2(30 CHAR) NOT NULL CHECK (responsibility IN
        ('QUALITY_INSPECTOR','FINANCE_CLERK','FINANCE_MANAGER','PROCUREMENT_CLERK','SALES_MANAGER')),
    PRIMARY KEY (username,responsibility)
);
