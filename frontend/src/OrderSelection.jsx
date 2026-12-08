import React, { useEffect, useState } from "react";

export default function OrderSelection({ request, orders, currency, Field, onPublished, canPublish }) {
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

  const decision = review?.assessment;
  const label = (value) => value.toLowerCase().replaceAll("_", " ");
  const ids = (values) => values.length ? values.map((id) => `#${id}`).join(", ") : "None";

  return <>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {canPublish && <section className="form-panel factory-panel">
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
    </section>}
    {!canPublish && reviews.length === 0 && <p>No saved selection reviews.</p>}
    {reviews.length > 0 && <section className="form-panel factory-panel">
      <h2>Saved selection reviews</h2>
      <ul className="factory-list">{reviews.map((entry) => <li key={entry.id}>
        <button type="button" className="btn secondary-btn" disabled={pending}
          onClick={() => run(() => request(`/factory/order-selection/${entry.id}`))}>
          Review #{entry.id} · {entry.approver ? "Approved" : entry.stale ? "Stale" : "Awaiting decision"} · {entry.author}
        </button>
      </li>)}</ul>
    </section>}
    {review && <section className="form-panel factory-panel">
      <h2>Review #{review.id}</h2>
      <p>Planning version {review.planningVersion} · {decision.feasible ? "Feasible in assessed window" : "Unable to verify a feasible selection"}</p>
      {review.stale && <p role="status">This review is stale. Generate a new assessment before publishing.</p>}
      <p>{decision.input.capacityMinutes} minutes of aggregate capacity · {decision.input.kerfMm} mm kerf per piece · {decision.input.start} to {decision.input.end} in factory time</p>
      <ul className="factory-list">
        <li>Proven optimum within the single-capacity model · {ids(decision.knapsack.orderIds)} · {decision.knapsack.minutes} min · {fmt.format(decision.knapsack.contributionCents / 100)} estimated contribution</li>
        <li>Sequential baseline · {ids(decision.sequential.orderIds)} · {decision.sequential.minutes} min · {fmt.format(decision.sequential.contributionCents / 100)} estimated contribution</li>
      </ul>
      {decision.selectedOrderIds && <p>Verified selection · {ids(decision.selectedOrderIds)}</p>}
      {decision.economics && <p>Proposed stock cost {fmt.format(decision.economics.materialCost)} ·
        {" "}Estimated direct cost {fmt.format(decision.economics.directCost)} ·
        {" "}Estimated contribution {fmt.format(decision.economics.contribution)}</p>}
      <h3>Order inputs and decisions</h3>
      <ul className="factory-list">{decision.candidates.map((row) => <li key={row.orderId}>
        #{row.orderId} · {row.recommendation.toLowerCase()} · {row.minutes} min{row.deliveryDate && ` · Due ${row.deliveryDate}`}
        {row.quoteVersion != null && ` · Quote ${row.quoteVersion} · ${fmt.format(row.price)} price · ${fmt.format(row.estimatedCost)} cost · ${fmt.format(row.expectedContribution)} contribution`}
        {row.validUntil && ` · Valid through ${row.validUntil}`} · {row.reason}
      </li>)}</ul>
      {decision.alternatives && <div>
        <h3>Evaluated order sets</h3>
        <p>Up to {decision.evaluationLimit} distinct sets. Finite-stock packing uses best fit with bounded exact feasibility checks. Greedy scheduling verifies candidate placements against factory resources and deadlines.</p>
        {decision.alternatives.map((alternative) => <details key={alternative.strategy}>
          <summary>{alternative.strategy} · {ids(alternative.orderIds)} · {label(alternative.outcome)}</summary>
          <ul className="factory-list">{alternative.checks.map((check, index) => <li key={index}>
            {label(check.stage)} · {check.subject} · {label(check.status)} · {check.detail}
          </li>)}</ul>
        </details>)}
      </div>}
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
      {review.approver ? <p>Approved by {review.approver}</p> : canPublish && review.assessment.feasible &&
        <button type="button" className="btn primary-btn" disabled={pending || review.stale} onClick={() => run(
          async () => {
            const approved = await request(`/factory/order-selection/${review.id}/approve`, { method: "POST", body: "{}" });
            await onPublished();
            return approved;
          }, "Selected orders confirmed and production schedule published.")}>Confirm and publish production</button>}
    </section>}
  </>;
}
