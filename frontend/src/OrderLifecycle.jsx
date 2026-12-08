import React, { useState } from "react";

export default function OrderLifecycle({ request, orderId, Field, Form, amount, refresh }) {
  const [impact, setImpact] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const scope = `/factory/orders/${orderId}`;

  async function run(work, notice) {
    setPending(true);
    setMessage(null);
    try {
      setImpact(await work());
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }

  const change = (action, reason) => run(async () => {
    const result = await request(`${scope}/lifecycle`, { method: "POST", body: JSON.stringify({
      action, version: impact.version, reason,
    }) });
    await refresh();
    return result;
  }, action === "CANCEL" ? "Order cancelled and eligible commitments released." : "Order closed.");

  const closed = impact && ["CANCELLED", "CLOSED"].includes(impact.status);
  const rows = impact ? [
    ...impact.commitments.map((row) => `${row.kind === "ROUTED" ? "Routed batch" : "Cutting plan"} #${row.id} · Orders ${row.orderIds.join(", ")} · Stock ${row.stockIds.join(", ")}`),
    ...impact.assignments.map((row) => `${row.code} · Assignment #${row.id} · ${row.status.toLowerCase()}`),
    ...impact.dependencies.map((row) => `${row.operation} depends on ${row.predecessor}`),
    ...impact.openPurchases.map((row) => `Purchase #${row.id} · ${row.status.toLowerCase()}`),
    ...impact.shipments.map((row) => `Shipment ${row.reference} · ${row.quantity} units · ${row.status.toLowerCase()}`),
    ...impact.invoices.map((row) => `Invoice ${row.reference} · ${row.quantity} units · ${row.status.toLowerCase()}`),
  ] : [];
  return <div>
    <button type="button" className="btn secondary-btn" disabled={pending}
      onClick={() => run(() => request(`${scope}/impact`))}>Review order impact</button>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {impact && <>
      <p><strong>{impact.status.toLowerCase()}</strong> · Reviewed planning version {impact.version}</p>
      {rows.length > 0 && <ul className="factory-list">{rows.map((row, index) => <li key={index}>{row}</li>)}</ul>}
      <p>{impact.money.activeUnitsInvoiced} units invoiced · {amount(impact.money.outstanding)} outstanding · {impact.money.ledgerEntries} ledger entries</p>
      {!closed && <>
        {impact.cancelAllowed ? <Form label="Cancel order" busy={pending} onSave={(v) => change("CANCEL", v.reason)}>
          <Field label="Order cancellation reason" name="reason" maxLength="250" />
        </Form> : <p>Cancellation is blocked. {impact.cancelBlockers.join(" ")}</p>}
        {impact.closeAllowed ? <Form label="Close order" busy={pending} onSave={(v) => change("CLOSE", v.reason)}>
          <Field label="Order closure reason" name="reason" maxLength="250" />
        </Form> : <p>Closure is blocked. {impact.closeBlockers.join(" ")}</p>}
      </>}
    </>}
  </div>;
}
