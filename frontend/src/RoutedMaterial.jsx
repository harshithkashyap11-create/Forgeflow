import React, { useState } from "react";

export default function RoutedMaterial({ request, job, auth, Field, Form }) {
  const [data, setData] = useState(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const canMeasure = auth.employeeId === job.employeeId && job.status === "IN_PROGRESS";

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
      {data.bars.map((bar) => <section className="factory-panel" key={bar.stockId}>
        <h4>Stock #{bar.stockId} · {bar.stockLength} mm</h4>
        {bar.recorded ? <p>Measured · {bar.recorded.reusableMm} mm reusable · {bar.recorded.scrapMm} mm scrap · {bar.recorded.lossMm} mm cutting loss</p> :
          <ul className="factory-list">{bar.expected.map((cut) => <li key={`${cut.orderId}/${cut.component}`}>
            Order #{cut.orderId} · {cut.component} · {cut.quantity} × {cut.length} mm
          </li>)}</ul>}
        {canMeasure && !bar.recorded && <Form label="Save bar measurements" busy={pending}
          onSave={(fields) => run(async () => {
            await request(`/factory/jobs/${job.id}/material/${bar.stockId}`, { method: "POST", body: JSON.stringify({
              reusableMm: Number(fields.reusableMm), scrapMm: Number(fields.scrapMm), lossMm: Number(fields.lossMm),
              outputs: bar.expected.map((cut, index) => ({
                orderId: cut.orderId, component: cut.component, length: Number(fields[`len${index}`]), quantity: Number(fields[`qty${index}`]),
              })),
            }) });
            await load();
          }, "Measured output recorded.")}>
          {bar.expected.map((cut, index) => <React.Fragment key={`${cut.orderId}/${cut.component}`}>
            <Field label={`Order #${cut.orderId} ${cut.component} quantity`} name={`qty${index}`} type="number" min="1" />
            <Field label={`Order #${cut.orderId} ${cut.component} measured length (mm)`} name={`len${index}`} type="number" min="1" />
          </React.Fragment>)}
          <Field label="Reusable length (mm)" name="reusableMm" type="number" min="0" />
          <Field label="Scrap length (mm)" name="scrapMm" type="number" min="0" />
          <Field label="Cutting losses (mm)" name="lossMm" type="number" min="0" />
        </Form>}
      </section>)}
    </>}
  </>;
}
