-- SQL*Plus output is stable for comparison between isolated source and restored owners.
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET HEADING OFF FEEDBACK OFF VERIFY OFF ECHO OFF PAGESIZE 0 LINESIZE 200 TRIMSPOOL ON
ALTER SESSION SET NLS_NUMERIC_CHARACTERS='.,';
SELECT metric || '=' || TO_CHAR(value,'FM99999999999999999990D00') FROM (
    SELECT 'accounts' metric,COUNT(*) value FROM employee_accounts
    UNION ALL SELECT 'assignments',COUNT(*) FROM assignments
    UNION ALL SELECT 'assignments_with_instants',COUNT(*) FROM assignments WHERE start_epoch IS NOT NULL AND end_epoch IS NOT NULL
    UNION ALL SELECT 'cancelled_orders',COUNT(*) FROM factory_orders WHERE lifecycle_status='CANCELLED'
    UNION ALL SELECT 'closed_orders',COUNT(*) FROM factory_orders WHERE lifecycle_status='CLOSED'
    UNION ALL SELECT 'delivered_quantity',COALESCE(SUM(quantity),0) FROM shipments WHERE status='DELIVERED'
    UNION ALL SELECT 'invoice_value',COALESCE(SUM(l.line_amount),0) FROM invoices i JOIN invoice_lines l ON l.invoice_id=i.id WHERE i.status='ISSUED'
    UNION ALL SELECT 'measurements',COUNT(*) FROM routed_bar_measurements
    UNION ALL SELECT 'orders',COUNT(*) FROM factory_orders
    UNION ALL SELECT 'planning_version',planning_version FROM factory_planning_state WHERE factory_id=1
    UNION ALL SELECT 'rejected_cut_quantity',COALESCE(SUM(quantity),0) FROM routed_rejected_cuts
    UNION ALL SELECT 'scenario_snapshots',COUNT(*) FROM factory_scenario_inputs
    UNION ALL SELECT 'schema_version',MAX(version_no) FROM forgeflow_schema_history
    UNION ALL SELECT 'stock_units',COUNT(*) FROM stock_units
    UNION ALL SELECT 'stock_with_parents',COUNT(*) FROM stock_units WHERE parent_id IS NOT NULL
    UNION ALL SELECT 'unconsumed_stock_value',COALESCE(SUM(cost),0) FROM stock_units WHERE status IN ('AVAILABLE','RESERVED')
)
ORDER BY metric;
EXIT SUCCESS
