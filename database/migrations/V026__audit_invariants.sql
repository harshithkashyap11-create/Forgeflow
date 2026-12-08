CREATE OR REPLACE PROCEDURE ff_assert_factory_integrity (
    p_from_date IN DATE DEFAULT NULL,
    p_to_date   IN DATE DEFAULT NULL
) AUTHID CURRENT_USER AS
    invalid NUMBER;
BEGIN
    IF p_from_date IS NOT NULL AND p_to_date IS NOT NULL AND p_from_date > p_to_date THEN
        RAISE_APPLICATION_ERROR(-20160, 'Invalid verification date range');
    END IF;

    SELECT COUNT(*) INTO invalid
    FROM routed_bar_measurements m JOIN stock_units s ON s.id=m.stock_id
    WHERE (p_from_date IS NULL OR m.measured_at >= TRUNC(p_from_date))
      AND (p_to_date IS NULL OR m.measured_at < TRUNC(p_to_date)+1)
      AND s.length_mm <> m.reusable_mm+m.scrap_mm+m.loss_mm+
        (SELECT COALESCE(SUM(c.length_mm*c.quantity),0) FROM routed_measured_cuts c
         WHERE c.batch_id=m.batch_id AND c.stock_id=m.stock_id);
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20161, 'Routed output lengths do not reconcile'); END IF;

    SELECT COUNT(*) INTO invalid FROM routed_batches b WHERE b.material_status='CONSUMED' AND
        (SELECT COALESCE(SUM(s.cost-COALESCE(child.cost,0)),0)
         FROM routed_batch_bars bars JOIN stock_units s ON s.id=bars.stock_id
         LEFT JOIN stock_units child ON child.parent_id=s.id WHERE bars.batch_id=b.id)
        <> (SELECT COALESCE(SUM(o.actual_material_cost),0) FROM routed_batch_orders o WHERE o.batch_id=b.id);
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20162, 'Routed material values do not reconcile'); END IF;

    SELECT COUNT(*) INTO invalid FROM purchase_lines l WHERE l.accepted_units <>
        (SELECT COALESCE(SUM(r.accepted_units),0) FROM purchase_receipts r WHERE r.line_id=l.id);
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20163, 'Purchase receipt balances do not reconcile'); END IF;

    SELECT COUNT(*) INTO invalid FROM factory_orders o WHERE
        (SELECT COALESCE(SUM(s.quantity),0) FROM shipments s WHERE s.order_id=o.id AND s.status<>'CANCELLED') >
        (SELECT COALESCE(SUM(q.accepted_quantity),0) FROM quality_inspections q WHERE q.order_id=o.id);
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20164, 'Shipment commitments exceed accepted quantities'); END IF;

    SELECT COUNT(*) INTO invalid FROM invoice_lines l JOIN invoices i ON i.id=l.invoice_id WHERE i.status='ISSUED' AND l.line_amount <
        (SELECT COALESCE(SUM(a.amount),0) FROM invoice_payment_allocations a WHERE a.invoice_id=i.id
         AND NOT EXISTS (SELECT 1 FROM order_financial_records r WHERE r.reversed_id=a.payment_id));
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20165, 'Invoice allocations exceed invoice amounts'); END IF;

    SELECT COUNT(*) INTO invalid FROM assignments a JOIN assignments b
      ON a.id<b.id AND (a.employee_id=b.employee_id OR a.machine_id=b.machine_id)
      AND a.start_epoch < b.end_epoch AND b.start_epoch < a.end_epoch
    WHERE a.status IN ('ASSIGNED','IN_PROGRESS','PAUSED') AND b.status IN ('ASSIGNED','IN_PROGRESS','PAUSED');
    IF invalid <> 0 THEN RAISE_APPLICATION_ERROR(-20166, 'Active resource commitments overlap'); END IF;
END;
/
DECLARE n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_errors WHERE name='FF_ASSERT_FACTORY_INTEGRITY' AND type='PROCEDURE' AND attribute='ERROR';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20167, 'Review procedure compilation errors before marking this migration applied'); END IF;
END;
/
