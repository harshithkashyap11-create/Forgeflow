-- Read-only examples for an isolated schema.

-- Queued stock in a compatibility group, with remnant share.
SELECT s.material,s.grade,s.profile,COUNT(*) units,SUM(s.length_mm) available_mm,
       SUM(CASE WHEN s.parent_id IS NOT NULL THEN s.length_mm ELSE 0 END) remnant_mm
FROM stock_units s
WHERE s.status='AVAILABLE'
  AND NOT EXISTS (SELECT 1 FROM stock_returns r WHERE r.stock_id=s.id)
  AND NOT EXISTS (SELECT 1 FROM stock_controls c WHERE c.stock_id=s.id)
GROUP BY s.material,s.grade,s.profile ORDER BY s.material,s.grade,s.profile;

-- Versioned route traversal, including depth, from predecessor-free operations.
WITH route_roots AS (
  SELECT o.revision_id,o.operation_code FROM product_operations o
  WHERE NOT EXISTS (SELECT 1 FROM product_route_edges e
    WHERE e.revision_id=o.revision_id AND e.operation_code=o.operation_code)
), walking (revision_id,operation_code,route_depth) AS (
  SELECT revision_id,operation_code,0 FROM route_roots
  UNION ALL
  SELECT e.revision_id,e.operation_code,w.route_depth+1 FROM walking w
  JOIN product_route_edges e ON e.revision_id=w.revision_id AND e.predecessor_code=w.operation_code
)
SELECT revision_id,operation_code,MAX(route_depth) dependency_depth
FROM walking GROUP BY revision_id,operation_code ORDER BY revision_id,dependency_depth,operation_code;

-- Each invoice and its share of outstanding receivables by order.
WITH allocated AS (
  SELECT a.invoice_id,SUM(a.amount) amount FROM invoice_payment_allocations a
  WHERE NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=a.payment_id)
  GROUP BY a.invoice_id
)
SELECT i.order_id,i.reference,i.issued_date,l.line_amount,l.line_amount-COALESCE(a.amount,0) outstanding,
       SUM(l.line_amount-COALESCE(a.amount,0)) OVER(PARTITION BY i.order_id) order_outstanding
FROM invoices i JOIN invoice_lines l ON l.invoice_id=i.id LEFT JOIN allocated a ON a.invoice_id=i.id
WHERE i.status='ISSUED' ORDER BY i.order_id,i.issued_date,i.id;
