import React, { useEffect, useState } from "react";

export default function Sandbox({ request, orders, products, currency, Field }) {
  const [chosen, setChosen] = useState([]);
  const [withOrder, setWithOrder] = useState(false);
  const [withShift, setWithShift] = useState(false);
  const [records, setRecords] = useState([]);
  const [scenario, setScenario] = useState(null);
  const [replay, setReplay] = useState(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const fmt = new Intl.NumberFormat("en-IN", { style: "currency", currency: scenario?.report.currency ?? currency });
  async function load() { setRecords(await request("/factory/sandbox")); }
  useEffect(() => { load().catch((failure) => setError(failure.message)); }, []);

  async function run(callback) {
    setPending(true);
    setError("");
    try {
      setScenario(await callback());
      setReplay(null);
      await load();
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  async function replaySaved() {
    setPending(true);
    setError("");
    setReplay(null);
    try {
      setReplay(await request(`/factory/sandbox/${scenario.id}/replay`));
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  function submit(event) {
    event.preventDefault();
    const v = Object.fromEntries(new FormData(event.currentTarget));
    const baseline = { priority: chosen, capacityMinutes: Number(v.capacityMinutes), kerfMm: Number(v.kerfMm), start: v.start, end: v.end };
    const additionalShift = withShift ? { employeeId: Number(v.employeeId), start: v.shiftFrom, end: v.shiftTo } : null;
    const newOrder = withOrder ? { productRevision: Number(v.productRevision), quantity: Number(v.quantity),
      deliveryDate: v.deliveryDate, price: v.price, otherDirectCost: v.otherDirectCost } : null;
    const assumptions = { name: v.name, baseline, additionalShift, newOrder, materialPriceMultiplier: v.multiplier,
      allowRemnants: v.remnants === "yes", unavailableMachine: v.machineId ? Number(v.machineId) : null };
    run(() => request("/factory/sandbox", { method: "POST", body: JSON.stringify(assumptions) }));
  }

  const best = scenario?.report.bestFeasible;
  return <>
    {error && <p role="alert" className="notice error">{error}</p>}
    <section className="form-panel factory-panel">
      <h2>Factory Sandbox</h2>
      <p>Compare a new order or factory assumptions against the current baseline. Saved scenarios never publish live work.</p>
      <form onSubmit={submit}>
        <fieldset className="factory-order-picker"><legend>Product quotations to compare</legend>
          {orders.map((order) => <label key={order.id}><input type="checkbox" checked={chosen.includes(order.id)}
            onChange={(event) => setChosen(event.target.checked ? [...chosen, order.id] : chosen.filter((id) => id !== order.id))} />
            #{order.id} · {order.customer}</label>)}
          {!orders.length && <p>No existing quotations selected.</p>}
        </fieldset>
        <div className="factory-fields">
          <Field label="Scenario name" name="name" maxLength="100" />
          <Field label="Planning start" name="start" type="datetime-local" />
          <Field label="Planning end" name="end" type="datetime-local" />
          <Field label="Aggregate minutes budget" name="capacityMinutes" type="number" min="1" max="10080" value="480" />
          <Field label="Saw kerf (mm)" name="kerfMm" type="number" min="0" max="999999" value="3" />
          <Field label="Material cost multiplier" name="multiplier" type="number" min="0.10" max="10" step="0.0001" value="1" />
          <Field label="Allow reusable remnants" name="remnants" options={[["yes", "Allow"], ["no", "Exclude"]]} />
          <Field label="Unavailable machine ID" name="machineId" type="number" min="1" optional />
        </div>
        <label className="field"><input type="checkbox" checked={withShift}
          onChange={(event) => setWithShift(event.target.checked)} /> Add an employee shift</label>
        {withShift && <div className="factory-fields">
          <Field label="Employee ID" name="employeeId" type="number" min="1" />
          <Field label="Added shift starts" name="shiftFrom" type="time" /><Field label="Added shift ends" name="shiftTo" type="time" />
        </div>}
        {products.length > 0 && <label className="field"><input type="checkbox" checked={withOrder}
          onChange={(event) => setWithOrder(event.target.checked)} /> Include a hypothetical order</label>}
        {withOrder && <div className="factory-fields">
          <Field label="Hypothetical product" name="productRevision" options={products.map((product) => [product.id, product.name])} />
          <Field label="Hypothetical quantity" name="quantity" type="number" min="1" max="2000" />
          <Field label="Hypothetical due date" name="deliveryDate" type="date" />
          <Field label="Hypothetical selling price" name="price" type="number" min="0" step="0.01" />
          <Field label="Other direct cost" name="otherDirectCost" type="number" min="0" step="0.01" value="0" />
        </div>}
        <button className="btn primary-btn" disabled={pending || (!chosen.length && !withOrder)}>Run and save scenario</button>
      </form>
    </section>
    {records.length>0 && <section className="form-panel factory-panel">
      <h2>Saved scenarios</h2>
      <ul className="factory-list">{records.map((item) => <li key={item.id}><button type="button" disabled={pending}
        className="btn secondary-btn" onClick={() => run(() => request(`/factory/sandbox/${item.id}`))}>
        {item.name} · Planning version {item.planningVersion}</button></li>)}</ul>
    </section>}
    {scenario && <section className="form-panel factory-panel">
      <h2>{scenario.name}</h2>
      <p>Planning version {scenario.planningVersion} · {best == null ? "No candidate verified feasible" : `Best verified candidate ${best + 1}`}</p>
      {scenario.snapshot ? <>
        <p>Inputs captured {new Date(scenario.snapshot.capturedAt).toLocaleString()} · Policy {scenario.snapshot.policyVersion}</p>
        <button type="button" className="btn secondary-btn" disabled={pending} onClick={replaySaved}>Replay captured inputs</button>
      </> : <p>Historical result · No input snapshot is available for replay.</p>}
      {replay && <p role="status">{replay.detail}</p>}
      {replay?.status === "DIFFERENT" && <Candidate title="Replayed baseline" data={replay.recomputed.baseline} fmt={fmt} />}
      <p>{scenario.report.limitations}</p>
      {scenario.report.contributionDifferenceCents != null &&
        <p>Contribution difference from baseline {fmt.format(scenario.report.contributionDifferenceCents / 100)}</p>}
      <Candidate title="Baseline" data={scenario.report.baseline} fmt={fmt} />
      {scenario.report.alternatives.map((option, index) => <Candidate key={index}
        title={`Candidate ${index + 1} · ${option.strategy} · ${option.minutesBudget} min`}
        data={option.assessment} fmt={fmt} />)}
    </section>}
  </>;
}

function Candidate({title,data,fmt}) {
  return <details><summary>{title} · {data.feasible ? "Feasible" : "Unverified"}</summary>
    {data.economics && <p>{fmt.format(data.economics.materialCost)} packed stock cost ·
      {" "}{fmt.format(data.economics.directCost)} estimated direct cost ·
      {" "}{fmt.format(data.economics.contribution)} estimated contribution</p>}
    <p>{fmt.format(data.knapsack.contributionCents/100)} contribution in the minutes model ·
      {" "}{data.packing.length} stock units · {data.schedule.length} placed operations</p>
    <ul className="factory-list">{data.issues.map((issue) => <li key={issue}>{issue}</li>)}</ul>
    <ul className="factory-list">{data.schedule.map((slot) => <li key={slot.workOrder}>
      {slot.workOrder} · Employee #{slot.employeeId} · Machine #{slot.machineId} · {slot.start} to {slot.end}
    </li>)}</ul>
  </details>;
}
