import React, { useEffect, useState } from "react";

export default function OrderSelection({ request, orders, currency, Field, onPublished }) {
  const [priority, setPriority] = useState([]);
  const [reviews, setReviews] = useState([]);
  const [review, setReview] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const fmt = new Intl.NumberFormat("en-IN", { style: "currency", currency });

  async function load() {
    setReviews(await request("/factory/order-selection"));
  }
  useEffect(() => { load().catch((error) => setMessage({ error: error.message })); }, []);

  async function run(action, notice) {
    setMessage(null);
    setPending(true);
    try {
      setReview(await action());
      await load();
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }

  return <>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    <section className="form-panel factory-panel">
      <h2>Product order selection</h2>
      <p>Choose orders in priority order. The aggregate minutes model compares expected contribution, then checks
        the chosen set against compatible stock, available resources and operation dependencies.</p>
      <form onSubmit={(event) => {
        event.preventDefault();
        const fields = Object.fromEntries(new FormData(event.currentTarget));
        run(() => request("/factory/order-selection", { method: "POST", body: JSON.stringify({
          ...fields, capacityMinutes: Number(fields.capacityMinutes), kerfMm: Number(fields.kerfMm), priority,
        }) }));
      }}>
        <fieldset className="factory-order-picker">
          <legend>Product quotations</legend>
          {orders.map((order) => <label key={order.id}><input type="checkbox" checked={priority.includes(order.id)}
            onChange={(event) => setPriority(event.target.checked ? [...priority, order.id] : priority.filter((id) => id !== order.id))} />
            #{order.id} · {order.customer}{priority.includes(order.id) ? ` · Priority ${priority.indexOf(order.id) + 1}` : ""}
          </label>)}
          {!orders.length && <p>No product quotations to select.</p>}
        </fieldset>
        <div className="factory-fields">
          <Field label="Capacity budget (minutes)" name="capacityMinutes" type="number" value="480" min="1" max="10080" />
          <Field label="Kerf (mm)" name="kerfMm" type="number" value="3" min="0" max="999999" />
          <Field label="Planning window starts" name="start" type="datetime-local" />
          <Field label="Planning window ends" name="end" type="datetime-local" />
        </div>
        <button className="btn primary-btn" disabled={pending || priority.length === 0}>Assess orders</button>
      </form>
    </section>
    {reviews.length > 0 && <section className="form-panel factory-panel">
      <h2>Saved selection reviews</h2>
      <ul className="factory-list">{reviews.map((entry) => <li key={entry.id}>
        <button type="button" className="btn secondary-btn" disabled={pending}
          onClick={() => run(() => request(`/factory/order-selection/${entry.id}`))}>
          Review #{entry.id} · {entry.approver ? "Approved" : "Awaiting decision"} · {entry.author}
        </button>
      </li>)}</ul>
    </section>}
    {review && <section className="form-panel factory-panel">
      <h2>Review #{review.id}</h2>
      <p>Planning version {review.planningVersion} · {review.assessment.feasible ? "Feasible in assessed window" : "Unable to verify a feasible selection"}</p>
      <p>Single-capacity model optimum {fmt.format(review.assessment.knapsack.contributionCents / 100)} ·
        Sequential baseline {fmt.format(review.assessment.sequential.contributionCents / 100)}</p>
      {review.assessment.economics && <p>Proposed stock cost {fmt.format(review.assessment.economics.materialCost)} ·
        {" "}Estimated direct cost {fmt.format(review.assessment.economics.directCost)} ·
        {" "}Estimated contribution {fmt.format(review.assessment.economics.contribution)}</p>}
      <ul className="factory-list">{review.assessment.candidates.map((row) => <li key={row.orderId}>
        #{row.orderId} · {row.recommendation.toLowerCase()} · {row.minutes} min · {fmt.format(row.expectedContribution)} contribution{row.estimatedCost != null && ` · ${fmt.format(row.estimatedCost)} cost`} · {row.reason}
      </li>)}</ul>
      {review.assessment.issues.length > 0 && <ul className="factory-list">{review.assessment.issues.map((issue) => <li key={issue}>{issue}</li>)}</ul>}
      {!!review.assessment.packing?.length && <details><summary>Proposed stock and cuts</summary>
        <ul className="factory-list">{review.assessment.packing.map((bar) => <li key={bar.stockId}>
          Stock #{bar.stockId} · {bar.cuts.map((cut) =>
            `Order #${cut.orderId} ${cut.component}, ${cut.quantity} × ${cut.length} mm`).join(" · ")} · {bar.tailMm} mm tail
        </li>)}</ul>
      </details>}
      {review.assessment.schedule.length > 0 && <details><summary>Proposed operation slots</summary>
        <ul className="factory-list">{review.assessment.schedule.map((slot) => <li key={slot.workOrder}>
          {slot.workOrder} · Employee #{slot.employeeId} · Machine #{slot.machineId} · {slot.start} to {slot.end}
        </li>)}</ul>
      </details>}
      {review.approver ? <p>Approved by {review.approver}</p> : review.assessment.feasible &&
        <button type="button" className="btn primary-btn" disabled={pending} onClick={() => run(
          async () => {
            const approved = await request(`/factory/order-selection/${review.id}/approve`, { method: "POST", body: "{}" });
            await onPublished();
            return approved;
          }, "Selected orders confirmed and production schedule published.")}>Confirm and publish production</button>}
    </section>}
  </>;
}
