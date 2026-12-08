import React, { useState } from "react";

export default function Executive({ request, auth, Field, Form }) {
  const [range, setRange] = useState(null);
  const [report, setReport] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);

  async function refresh(values) {
    setReport(await request(`/factory/executive?from=${values.from}&to=${values.to}`));
    setRange(values);
  }

  async function run(action, note) {
    setPending(true);
    setMessage(null);
    try {
      await action();
      if (note) setMessage({ notice: note });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }

  function record(path, values, notice) {
    return run(async () => {
      await request(`/factory/operating-expenses${path}`, { method: "POST", body: JSON.stringify(values) });
      if (range) await refresh(range);
    }, notice);
  }

  const money = new Intl.NumberFormat("en-IN", { style: "currency", currency: report?.currency ?? "INR" });
  const format = (value) => value == null ? "Costs pending" : money.format(value);
  const rate = (count, total) => total ? `${(count / total * 100).toFixed(1)}%` : "No eligible records";

  return <>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    <section className="form-panel factory-panel">
      <h2>Executive performance</h2>
      <Form label="Show period results" busy={pending} onSave={(v) => run(() => refresh(v))}>
        <Field label="Period starts" name="from" type="date" />
        <Field label="Period ends" name="to" type="date" />
      </Form>
      {report && <>
        <p>{report.from}–{report.to} · Calculated {new Date(report.asOf).toLocaleString()}</p>
        <p>Revenue follows active invoices by issue date. Receivables use current allocations. Order costs use the records available at report time, so late entries and reversals can change earlier periods.</p>
        <dl className="finance-grid">
          <dt>Invoiced revenue</dt><dd>{format(report.revenue)}</dd>
          <dt>Payments received</dt><dd>{format(report.cashReceived)}</dd>
          <dt>Receivables for period invoices</dt><dd>{format(report.receivables)}</dd>
          <dt>Order contribution</dt><dd>{format(report.contribution)}</dd>
          <dt>Operating expenses</dt><dd>{format(report.overhead)}</dd>
          <dt>Operating profit</dt><dd>{format(report.operatingProfit)}</dd>
          <dt>Measured material yield</dt><dd>{rate(report.material.FINISHED_MM, report.material.INPUT_MM)}</dd>
          <dt>Remnant share of consumed input</dt><dd>{rate(report.material.REUSED_MM, report.material.INPUT_MM)}</dd>
          <dt>Machine time used versus booked</dt><dd>{rate(report.machine.ACTIVE_SECONDS, report.machine.BOOKED_SECONDS)}</dd>
          <dt>On-time delivery by units with due date</dt><dd>{rate(report.delivery.ON_TIME, report.delivery.WITH_DUE_DATE)}</dd>
          <dt>Inspection rejection rate</dt><dd>{rate(report.quality.REJECTED, report.quality.ACCEPTED + report.quality.REJECTED + report.quality.REWORK)}</dd>
        </dl>
        {report.unresolvedCostOrders > 0 && <p>{report.unresolvedCostOrders} orders have unrecorded costs.</p>}
        <details><summary>Invoiced orders</summary>
          {report.orders.length ? <ul className="factory-list">{report.orders.map((order) => <li key={order.orderId}>
            Order #{order.orderId} · {order.unitsInvoiced} units · {format(order.revenue)} revenue · {format(order.appliedCost)} cost · {format(order.contribution)} contribution
          </li>)}</ul> : <p>No invoiced orders in the period.</p>}
        </details>
        <details><summary>Orders at risk</summary>
          {report.atRisk.length ? <ul className="factory-list">{report.atRisk.map((order) => <li key={order.ORDER_ID}>
            Order #{order.ORDER_ID} · {order.CUSTOMER} · {order.DUE_UNITS} undelivered · Due {String(order.DELIVERY_DATE).slice(0,10)}
          </li>)}</ul> : <p>No due or overdue product commitments in the period's risk window.</p>}
        </details>
      </>}
    </section>
    {auth.canRecordFinance && <section className="form-panel factory-panel">
      <h2>Factory operating expenses</h2>
      <Form label="Record operating expense" busy={pending} onSave={(v) => record("", v, "Operating expense saved.")}>
        <Field label="Expense reference" name="reference" maxLength="100" />
        <Field label="Expense date" name="date" type="date" />
        <Field label="Expense amount" name="amount" type="number" min="0.01" step="0.01" />
        <Field label="Expense description" name="description" maxLength="250" />
      </Form>
      {report?.expenses.length > 0 && <ul className="factory-list">{report.expenses.map((entry) => <li key={entry.ID}>
        {entry.REFERENCE} · {format(entry.AMOUNT)} · {entry.DESCRIPTION}
        {auth.canReverseFinance && entry.AMOUNT > 0 && !report.expenses.some((row) => row.REVERSED_ID === entry.ID) &&
          <Form label="Reverse operating expense" busy={pending}
            onSave={(v) => record(`/${entry.ID}/reverse`,v,"Operating expense reversed.")}>
            <Field label="Operating expense reversal reason" name="reason" maxLength="250" />
          </Form>}
      </li>)}</ul>}
    </section>}
  </>;
}
