-- Read-only assertions. Run with writers stopped, connected to an isolated test schema.
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM forgeflow_schema_history WHERE version_no BETWEEN 1 AND 31;
  IF n <> 31 THEN RAISE_APPLICATION_ERROR(-20101, 'Expected schema versions 1 through 31'); END IF;
  SELECT COUNT(*) INTO n FROM routed_batch_cuts c JOIN routed_bar_measurements m
    ON m.batch_id=c.batch_id AND m.stock_id=c.stock_id
    LEFT JOIN routed_measured_cuts a ON a.batch_id=c.batch_id AND a.stock_id=c.stock_id
      AND a.order_id=c.order_id AND a.component_code=c.component_code
    WHERE (a.batch_id IS NOT NULL AND a.length_mm<>c.length_mm)
      OR c.quantity <> COALESCE(a.quantity,0)+(SELECT COALESCE(SUM(r.quantity),0) FROM routed_rejected_cuts r
        WHERE r.batch_id=c.batch_id AND r.stock_id=c.stock_id AND r.order_id=c.order_id AND r.component_code=c.component_code);
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20151, 'Measured cut dispositions do not conserve planned pieces'); END IF;
  SELECT COUNT(*) INTO n FROM routed_bar_measurements m
    WHERE m.scrap_mm < (SELECT COALESCE(SUM(r.length_mm*r.quantity),0) FROM routed_rejected_cuts r
      WHERE r.batch_id=m.batch_id AND r.stock_id=m.stock_id);
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20152, 'Rejected cut lengths exceed recorded scrap'); END IF;
  SELECT COUNT(*) INTO n FROM (
    SELECT c.batch_id,c.order_id,c.component_code,
      SUM(CASE WHEN b.replacement_plan_id IS NULL THEN c.quantity ELSE 0 END) AS required_pieces,
      SUM(COALESCE(a.quantity,0)) AS accepted_pieces
    FROM routed_batch_cuts c JOIN routed_batch_bars b ON b.batch_id=c.batch_id AND b.stock_id=c.stock_id
    JOIN routed_batches x ON x.id=b.batch_id
    LEFT JOIN routed_measured_cuts a ON a.batch_id=c.batch_id AND a.stock_id=c.stock_id
      AND a.order_id=c.order_id AND a.component_code=c.component_code
    WHERE x.material_status='CONSUMED' GROUP BY c.batch_id,c.order_id,c.component_code
  ) WHERE required_pieces<>accepted_pieces;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20153, 'Consumed routed batches have outstanding or duplicate output'); END IF;
  SELECT COUNT(*) INTO n FROM routed_batches b WHERE b.released_epoch IS NOT NULL AND (
    b.material_status <> 'RESERVED' OR EXISTS (SELECT 1 FROM routed_bar_measurements m WHERE m.batch_id=b.id)
    OR EXISTS (SELECT 1 FROM routed_batch_orders o JOIN factory_orders f ON f.id=o.order_id
      WHERE o.batch_id=b.id AND COALESCE(f.lifecycle_status,'OPEN')<>'CANCELLED')
    OR EXISTS (SELECT 1 FROM routed_jobs j JOIN assignments a ON a.work_order=j.work_order
      WHERE j.batch_id=b.id AND a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED','COMPLETED')));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20154, 'Released routed batch has protected commitments'); END IF;
  SELECT COUNT(*) INTO n FROM factory_orders o WHERE o.lifecycle_status='CLOSED' AND (
    o.quantity<>(SELECT COALESCE(SUM(s.quantity),0) FROM shipments s WHERE s.order_id=o.id AND s.status='DELIVERED')
    OR o.quantity<>(SELECT COALESCE(SUM(l.quantity),0) FROM invoices i JOIN invoice_lines l ON i.id=l.invoice_id
      WHERE i.order_id=o.id AND i.status='ISSUED')
    OR EXISTS (SELECT 1 FROM invoices i JOIN invoice_lines l ON i.id=l.invoice_id
      WHERE i.order_id=o.id AND i.status='ISSUED' AND l.line_amount<>(
        SELECT COALESCE(SUM(a.amount),0) FROM invoice_payment_allocations a WHERE a.invoice_id=i.id
        AND NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=a.payment_id))));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20155, 'Closed order has unfulfilled deliveries or receivables'); END IF;
  SELECT COUNT(*) INTO n FROM stock_returns r JOIN stock_units s ON s.id=r.stock_id
    WHERE s.status <> 'AVAILABLE' OR s.parent_id IS NOT NULL;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20102, 'A returned unit is not an available original receipt'); END IF;
  SELECT COUNT(*) INTO n FROM order_financial_records r
    JOIN order_financial_records o ON o.id=r.reversed_id
    WHERE r.order_id<>o.order_id OR r.kind<>o.kind OR r.amount<>-o.amount OR o.reversed_id IS NOT NULL;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20103, 'A financial reversal does not match its original'); END IF;
  SELECT COUNT(*) INTO n FROM factory_plans p WHERE p.status='CONSUMED' AND
    (SELECT COALESCE(SUM(s.cost - COALESCE(child.cost,0)),0)
       FROM plan_bars b JOIN stock_units s ON s.id=b.stock_id
       LEFT JOIN stock_units child ON child.parent_id=s.id WHERE b.plan_id=p.id)
    <> (SELECT COALESCE(SUM(o.actual_material_cost),0) FROM plan_orders o WHERE o.plan_id=p.id);
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20104, 'Material values do not reconcile'); END IF;
  SELECT COUNT(*) INTO n FROM stock_units s WHERE
    (SELECT COALESCE(SUM(CASE WHEN m.action='RESERVE' THEN 1 WHEN m.action IN ('RELEASE','CONSUME') THEN -1 ELSE 0 END),0)
       FROM stock_movements m WHERE m.stock_id=s.id) <> CASE WHEN s.status='RESERVED' THEN 1 ELSE 0 END;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20125, 'Stock reservation movements do not reconcile'); END IF;
  SELECT COUNT(*) INTO n FROM factory_plans p WHERE p.status='CONSUMED' AND EXISTS
    (SELECT 1 FROM plan_orders o WHERE o.plan_id=p.id AND o.actual_material_cost IS NULL);
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20126, 'Consumed plan has missing material cost'); END IF;
  SELECT COUNT(*) INTO n FROM plan_bars b JOIN factory_plans p ON p.id=b.plan_id JOIN stock_units s ON s.id=b.stock_id
    WHERE p.status='CONSUMED' AND s.length_mm <> b.remnant_mm +
      (SELECT COALESCE(SUM(c.quantity * (o.length_mm+p.kerf_mm)),0) FROM plan_cuts c
       JOIN factory_orders o ON o.id=c.order_id WHERE c.plan_id=b.plan_id AND c.stock_id=b.stock_id);
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20127, 'Consumed plan lengths do not reconcile'); END IF;
  SELECT COUNT(*) INTO n FROM stock_units s WHERE (SELECT COUNT(*) FROM stock_units child WHERE child.parent_id=s.id)>1;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20128, 'A stock unit has duplicate remnants'); END IF;
  SELECT COUNT(*) INTO n FROM plan_bars b JOIN factory_plans p ON p.id=b.plan_id
    LEFT JOIN stock_units child ON child.parent_id=b.stock_id
    LEFT JOIN cutting_scrap scrap ON scrap.plan_id=b.plan_id AND scrap.stock_id=b.stock_id
    WHERE p.status='CONSUMED' AND
      (b.remnant_mm <> COALESCE(child.length_mm,0)+COALESCE(scrap.length_mm,0)
       OR (child.id IS NOT NULL AND scrap.stock_id IS NOT NULL));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20129, 'Reusable and scrap tails do not reconcile'); END IF;
  DBMS_OUTPUT.PUT_LINE('Schema, stock movements, lengths, material values, returns and financial reversals passed these checks.');
END;
/
BEGIN
  ff_assert_factory_integrity();
END;
/
EXIT SUCCESS
