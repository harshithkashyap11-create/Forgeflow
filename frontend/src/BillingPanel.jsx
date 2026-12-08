import React, { useState } from "react";

export default function BillingPanel({ request, orderId, auth, Field, Form, amount, readOnly }) {
  const [summary, setSummary] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const prefix = `/factory/orders/${orderId}/invoices`;

  async function run(path, body, notice) {
    setPending(true);
    setMessage(null);
    try {
      const data = await request(prefix + path, body == null ? {} : { method: "POST", body: JSON.stringify(body) });
      setSummary(data);
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }

  return <>
    <button type="button" className="btn secondary-btn" disabled={pending} onClick={() => run("")}>Show invoices and receivables</button>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {summary && <>
      <p>{summary.delivered} delivered · {summary.invoiced} invoiced · {summary.pending} available to invoice</p>
      <p>Invoice revenue {amount(summary.recognizedRevenue)} · Receivables {amount(summary.receivables)}</p>
      {!readOnly && auth.canRecordFinance && summary.pending > 0 && <Form label="Issue invoice" busy={pending}
        onSave={(v) => run("", { ...v, quantity: Number(v.quantity) }, "Invoice issued.")}>
        <Field label="Invoice reference" name="reference" maxLength="100" />
        <Field label="Invoice quantity" name="quantity" type="number" min="1" max={summary.pending} />
      </Form>}
      {summary.invoices.length > 0 && <ul className="factory-list">{summary.invoices.map((invoice) => {
        const active = invoice.status === "ISSUED";
        return <li key={invoice.id}>
          {invoice.reference} · {invoice.issuedDate} · {invoice.quantity} units · {amount(invoice.total)}
          {" · "}{active ? `${amount(invoice.outstanding)} outstanding` : "reversed"}
          {active && !readOnly && auth.canRecordFinance && invoice.outstanding > 0 && <>
            <Form label="Record invoice payment" busy={pending}
              onSave={(v) => run(`/${invoice.id}/payments`, v, "Invoice payment recorded.")}>
              <Field label="Payment reference" name="reference" maxLength="100" />
              <Field label="Payment amount" name="amount" type="number" min="0.01" max={invoice.outstanding} step="0.01" />
              <Field label="Payment date" name="date" type="date" />
            </Form>
            {summary.unallocatedPayments.length > 0 && <Form label="Allocate existing payment" busy={pending}
              onSave={(v) => run(`/${invoice.id}/allocations`, { ...v, paymentId: Number(v.paymentId) }, "Payment allocated.")}>
              <Field label="Existing payment" name="paymentId" options={summary.unallocatedPayments.map((payment) =>
                [payment.ID, `${payment.REFERENCE} · ${amount(payment.REMAINDER)} available`])} />
              <Field label="Allocation amount" name="amount" type="number" min="0.01" max={invoice.outstanding} step="0.01" />
            </Form>}
          </>}
          {active && !readOnly && auth.canReverseFinance && invoice.allocated === 0 &&
            <Form label="Reverse invoice" busy={pending}
              onSave={(v) => run(`/${invoice.id}/reverse`, v, "Invoice reversed.")}>
              <Field label="Invoice reversal reason" name="reason" maxLength="250" />
            </Form>}
        </li>;
      })}</ul>}
    </>}
  </>;
}
