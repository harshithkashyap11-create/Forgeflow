import React, { useState } from "react";

export default function RoutedMaterial({ request, job, auth, Field, Form }) {
  const [data, setData] = useState(null);
  const [replacement, setReplacement] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const canMeasure = (auth.employeeId === job.employeeId || auth.canPlan) && job.status === "IN_PROGRESS";

  async function load() {
    setData(await request(`/factory/jobs/${job.id}/material`));
  }

  async function run(work, notice) {
    setPending(true);
    setMessage(null);
    try {
      await work();
      if (notice) setMessage({ notice });
    } catch (error) {
      setMessage({ error: error.message });
    } finally {
      setPending(false);
    }
  }

  return <>
    <button type="button" className="btn secondary-btn" disabled={pending} onClick={() => run(load)}>
      Show batch material and measurements
    </button>
    {message && <p className="notice" role={message.error ? "alert" : "status"}>{message.error || message.notice}</p>}
    {data && <>
      <p>Batch #{data.batchId} · Minimum reusable length {data.remnantMinimumMm} mm · Planned kerf {data.kerfMm} mm</p>
      {data.replacementNeeds.length > 0 && <>
        <p role="status">Replacement cuts are outstanding. Production waits for accepted replacements.</p>
        <ul className="factory-list">{data.replacementNeeds.map((need) => <li key={`${need.orderId}/${need.component}`}>
          Order #{need.orderId} · {need.component} · {need.quantity} × {need.length} mm · {need.material} / {need.grade} / {need.profile}
        </li>)}</ul>
        {auth.factoryManager && <button type="button" className="btn secondary-btn" disabled={pending} onClick={() => run(async () => {
          setReplacement(await request(`/factory/routed-batches/${data.batchId}/replacement`));
        })}>Review replacement stock</button>}
      </>}
      {replacement && <>
        <p>{replacement.detail}</p>
        {replacement.status === "READY" && <>
          <ul className="factory-list">{replacement.bars.map((bar) => <li key={bar.stockId}>
            Stock #{bar.stockId} · {bar.cuts.map((cut) => `${cut.component} ${cut.quantity} × ${cut.length} mm`).join(", ")}
          </li>)}</ul>
          <Form label="Reserve reviewed replacement stock" busy={pending} onSave={(fields) => run(async () => {
            await request(`/factory/routed-batches/${data.batchId}/replacement`, { method: "POST",
              body: JSON.stringify({ version: replacement.version, reason: fields.reason }) });
            await load();
            setReplacement(null);
          }, "Replacement stock reserved.")}>
            <Field label="Replacement reason" name="reason" maxLength="250" />
          </Form>
        </>}
      </>}

      {data.bars.map((bar) => <section className="factory-panel" key={bar.stockId}>
        <h4>Stock #{bar.stockId} · {bar.stockLength} mm</h4>
        {bar.recorded ? <>
          <p>Measured · {bar.recorded.reusableMm} mm reusable · {bar.recorded.scrapMm} mm other scrap · {bar.recorded.lossMm} mm cutting loss</p>
          {bar.recorded.rejected.length > 0 && <ul className="factory-list">{bar.recorded.rejected.map((cut,index) => <li key={index}>
            Order #{cut.orderId} · {cut.component} · {cut.quantity} rejected at {cut.length} mm · {cut.reason}
          </li>)}</ul>}
        </> :
          <ul className="factory-list">{bar.expected.map((cut) => <li key={`${cut.orderId}/${cut.component}`}>
            Order #{cut.orderId} · {cut.component} · {cut.quantity} × {cut.length} mm
          </li>)}</ul>}
        {canMeasure && !bar.recorded && <Form label="Save bar measurements" busy={pending}
          onSave={(fields) => run(async () => {
            await request(`/factory/jobs/${job.id}/material/${bar.stockId}`, { method: "POST", body: JSON.stringify({
              reusableMm: Number(fields.reusableMm), scrapMm: Number(fields.scrapMm), lossMm: Number(fields.lossMm),
              outputs: bar.expected.map((cut, index) => ({
                orderId: cut.orderId, component: cut.component, length: Number(fields[`len${index}`]), quantity: Number(fields[`qty${index}`]),
              })).filter((cut) => cut.quantity > 0),
              rejected: bar.expected.map((cut, index) => ({
                orderId: cut.orderId, component: cut.component, length: Number(fields[`rejectedLength${index}`]),
                quantity: Number(fields[`rejectedQuantity${index}`]), reason: fields[`rejectedReason${index}`],
              })).filter((cut) => cut.quantity > 0),
            }) });
            await load();
          }, "Measured output recorded.")}>
          {bar.expected.map((cut, index) => <React.Fragment key={`${cut.orderId}/${cut.component}`}>
            <Field label={`Order #${cut.orderId} ${cut.component} quantity`} name={`qty${index}`} type="number" min="0" max={cut.quantity} />
            <Field label={`Order #${cut.orderId} ${cut.component} measured length (mm)`} name={`len${index}`} type="number" min="1" optional />
            <details><summary>Record rejected {cut.component} for order #{cut.orderId}</summary>
              <Field label="Rejected quantity" name={`rejectedQuantity${index}`} type="number" min="0" max={cut.quantity} optional />
              <Field label="Rejected piece length (mm)" name={`rejectedLength${index}`} type="number" min="1" optional />
              <Field label="Reason for rejected output" name={`rejectedReason${index}`} maxLength="250" optional />
            </details>
          </React.Fragment>)}
          <Field label="Reusable length (mm)" name="reusableMm" type="number" min="0" />
          <Field label="Scrap length (mm)" name="scrapMm" type="number" min="0" />
          <Field label="Cutting losses (mm)" name="lossMm" type="number" min="0" />
        </Form>}
      </section>)}
    </>}
  </>;
}
